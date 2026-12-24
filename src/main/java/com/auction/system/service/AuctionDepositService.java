package com.auction.system.service;

import static com.auction.system.service.WalletService.money;
import static com.auction.system.service.WalletService.nz;

import com.auction.system.domain.*;
import com.auction.system.repository.*;
import com.auction.system.service.dto.PageResponseDTO;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Đặt cọc tham gia phiên đấu giá (UC-AUT-BID-03/04/13, WAL-07).
 * <ul>
 *   <li>Trạng thái đăng ký/cọc của tôi trong phiên (số tiền cọc gợi ý = {@link #DEPOSIT_RATE} giá khởi điểm). Đăng ký, đặt cọc,
 *   hủy đăng ký do BiddingService xử lý. Đã khóa cọc thì không tự hủy được, muốn ngừng phải gửi khiếu nại.</li>
 *   <li>Sau khi phiên kết thúc/bị hủy, job định kỳ hoàn cọc cho người không thắng. Cọc của người thắng giữ nguyên LOCKED
 *   để khấu trừ khi thanh toán đơn hàng.</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class AuctionDepositService {

    private static final Logger LOG = LoggerFactory.getLogger(AuctionDepositService.class);

    public static final BigDecimal DEPOSIT_RATE = new BigDecimal("0.10");
    public static final String DEPOSIT_LOCKED = "LOCKED";
    public static final String DEPOSIT_RELEASED = "RELEASED";
    /** Trạng thái của dữ liệu cũ (trước đây hủy đăng ký được hoàn cọc ngay); gộp chung nhóm "đã hoàn" với RELEASED. */
    public static final String DEPOSIT_REFUNDED = "REFUNDED";
    public static final String DEPOSIT_DEDUCTED = "DEDUCTED";
    public static final String PARTICIPATION_CANCELLED = "CANCELLED";
    private static final Map<String, List<String>> STATUS_GROUPS = Map.of(
        DEPOSIT_LOCKED,
        List.of(DEPOSIT_LOCKED),
        DEPOSIT_RELEASED,
        List.of(DEPOSIT_RELEASED, DEPOSIT_REFUNDED),
        DEPOSIT_DEDUCTED,
        List.of(DEPOSIT_DEDUCTED)
    );

    private static final Set<String> OPEN_FOR_DEPOSIT = Set.of("SCHEDULED", "ACTIVE");
    private static final Set<String> CLOSED_STATUSES = Set.of("FINISHED", "ENDED", "CANCELLED", "REJECTED");
    private static final Set<String> FINISHED_STATUSES = Set.of("FINISHED", "ENDED");

    private final WalletService walletService;
    private final WalletRepository walletRepository;
    private final WalletTransactionRepository transactionRepository;
    private final DepositRepository depositRepository;
    private final AuctionRepository auctionRepository;
    private final AuctionParticipationRepository participationRepository;
    private final AuctionResultRepository auctionResultRepository;
    private final BidRepository bidRepository;
    private final ProductImageRepository productImageRepository;
    private final TransactionTemplate transactionTemplate;

    public AuctionDepositService(
        WalletService walletService,
        WalletRepository walletRepository,
        WalletTransactionRepository transactionRepository,
        DepositRepository depositRepository,
        AuctionRepository auctionRepository,
        AuctionParticipationRepository participationRepository,
        AuctionResultRepository auctionResultRepository,
        BidRepository bidRepository,
        ProductImageRepository productImageRepository,
        TransactionTemplate transactionTemplate
    ) {
        this.walletService = walletService;
        this.walletRepository = walletRepository;
        this.transactionRepository = transactionRepository;
        this.depositRepository = depositRepository;
        this.auctionRepository = auctionRepository;
        this.participationRepository = participationRepository;
        this.auctionResultRepository = auctionResultRepository;
        this.bidRepository = bidRepository;
        this.productImageRepository = productImageRepository;
        this.transactionTemplate = transactionTemplate;
    }

    /** Nguồn duy nhất cho số tiền cọc bắt buộc của một phiên (10% giá khởi điểm, làm tròn lên đến đồng). */
    public static BigDecimal requiredDeposit(Auction auction) {
        return nz(auction.getStartingPrice())
            .multiply(DEPOSIT_RATE)
            .setScale(0, RoundingMode.CEILING)
            .setScale(2, RoundingMode.UNNECESSARY);
    }

    // ------------------------------------------------------------------ Trạng thái đăng ký + cọc của tôi trong một phiên

    /**
     * Chỉ đọc trạng thái. Đăng ký / đặt cọc / hủy đăng ký dùng API của module Bidding (BiddingController):
     * POST /api/auctions/{id}/register, POST /api/auctions/{id}/deposit {amount}, POST /api/auctions/{id}/cancel-registration.
     * Ví được tạo sẵn ở đây vì confirmDeposit yêu cầu ví đã tồn tại.
     */
    @Transactional
    public Map<String, Object> getMyAuctionDeposit(Long auctionId) {
        User user = walletService.getCurrentUser();
        Auction auction = findAuction(auctionId);
        Wallet wallet = walletService.getOrCreateWallet(user.getId());
        Optional<Deposit> latest = depositRepository.findTopByAuctionIdAndBidderIdOrderByIdDesc(auctionId, user.getId());
        String participationStatus = participationRepository
            .findByAuctionIdAndBidderId(auctionId, user.getId())
            .map(AuctionParticipation::getEligibilityStatus)
            .orElse(null);
        boolean registered = participationStatus != null && !PARTICIPATION_CANCELLED.equalsIgnoreCase(participationStatus);
        boolean locked = latest.map(d -> DEPOSIT_LOCKED.equals(d.getStatus())).orElse(false);
        boolean own = isOwnAuction(auction, user.getId());
        boolean open =
            OPEN_FOR_DEPOSIT.contains(auction.getStatus()) && (auction.getEndAt() == null || auction.getEndAt().isAfter(Instant.now()));
        BigDecimal required = requiredDeposit(auction);
        BigDecimal available = nz(wallet.getCoinBalance());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("auctionId", auction.getId());
        data.put("auctionStatus", auction.getStatus());
        data.put("depositRate", DEPOSIT_RATE);
        data.put("requiredAmount", required);
        data.put("participationStatus", participationStatus);
        data.put("registered", registered);
        data.put("deposited", locked);
        data.put("depositId", latest.map(Deposit::getId).orElse(null));
        data.put("depositStatus", latest.map(Deposit::getStatus).orElse(null));
        data.put("depositAmount", latest.map(Deposit::getAmount).orElse(null));
        data.put("availableBalance", available);
        data.put("ownAuction", own);
        String reason = null;
        if (own) {
            reason = "Bạn là người bán của phiên này";
        } else if (!open) {
            reason = "Phiên không còn nhận đăng ký";
        } else if (!locked && available.compareTo(required) < 0) {
            reason = "Số dư khả dụng không đủ để đặt cọc";
        }
        data.put("canRegister", !own && open && !registered);
        data.put("canDeposit", !locked && reason == null);
        data.put("canCancel", registered && !locked && canCancel(auction, user.getId()));
        data.put("reason", reason);
        return data;
    }

    /** Cùng điều kiện với BiddingService.cancelAuctionRegistration (chưa kể khoản cọc đang khóa, đã kiểm tra ở nơi gọi). */
    private boolean canCancel(Auction auction, Long userId) {
        return (
            !"FINISHED".equalsIgnoreCase(auction.getStatus()) &&
            !"CANCELLED".equalsIgnoreCase(auction.getStatus()) &&
            !bidRepository.existsByAuctionIdAndBidderId(auction.getId(), userId)
        );
    }

    // ------------------------------------------------------------------ Hoàn cọc tự động sau khi phiên đóng

    /**
     * Job hoàn cọc: chạy ngoài transaction, mỗi khoản cọc được xử lý trong một transaction riêng
     * (lỗi ở một khoản không làm rollback cả lô). Mỗi khoản được chuyển LOCKED → RELEASED bằng UPDATE có điều kiện
     * trước khi cộng tiền, nên hai lượt chạy chồng nhau (hoặc nhiều instance) không thể hoàn trùng.
     */
    // SUPPORTS: scheduler gọi không có giao dịch bao ngoài -> mỗi khoản cọc chạy giao dịch riêng (TransactionTemplate);
    // khi được gọi trong một giao dịch sẵn có (vd. test @Transactional) thì tham gia giao dịch đó.
    @Scheduled(fixedDelayString = "${application.wallet.release-interval-ms:60000}", initialDelay = 30000)
    @Transactional(propagation = Propagation.SUPPORTS)
    public void releaseDepositsOfClosedAuctions() {
        List<Deposit> deposits = depositRepository.findLockedByAuctionStatusIn(CLOSED_STATUSES);
        if (deposits.isEmpty()) {
            return;
        }
        Map<Long, Auction> auctionById = auctionRepository
            .findAllById(deposits.stream().map(Deposit::getAuctionId).collect(Collectors.toSet()))
            .stream()
            .collect(Collectors.toMap(Auction::getId, Function.identity()));
        int released = 0;
        for (Deposit deposit : deposits) {
            Auction auction = auctionById.get(deposit.getAuctionId());
            if (auction == null) {
                continue;
            }
            try {
                Boolean done = transactionTemplate.execute(status -> releaseOne(deposit, auction));
                if (Boolean.TRUE.equals(done)) {
                    released++;
                    String reason = FINISHED_STATUSES.contains(auction.getStatus()) ? "phiên đã kết thúc" : "phiên đã bị hủy";
                    walletService.notifyQuietly(
                        deposit.getBidderId(),
                        "Đã hoàn " + money(deposit.getAmount()) + " tiền cọc phiên #AUC-" + auction.getId() + " về ví do " + reason + "."
                    );
                }
            } catch (RuntimeException ex) {
                LOG.error("Failed to release deposit {} of auction {}", deposit.getId(), deposit.getAuctionId(), ex);
            }
        }
        if (released > 0) {
            LOG.info("Released {} auction deposits", released);
        }
    }

    /** Hoàn một khoản cọc trong transaction hiện tại. Trả về {@code true} nếu đã cộng tiền ở lần gọi này. */
    private boolean releaseOne(Deposit deposit, Auction auction) {
        boolean finished = FINISHED_STATUSES.contains(auction.getStatus());
        if (finished) {
            // Phiên đã kết thúc nhưng chưa có AuctionResult: chưa biết ai thắng, để lượt chạy sau xử lý
            // (tránh hoàn nhầm cọc của người thắng).
            if (!auctionResultRepository.existsById(auction.getId())) {
                return false;
            }
            if (Objects.equals(winnerOf(auction.getId()), deposit.getBidderId())) {
                return false; // Cọc của người thắng được giữ để khấu trừ khi thanh toán.
            }
        }
        // Chiếm quyền hoàn tiền nguyên tử: chỉ một luồng chuyển được LOCKED → RELEASED.
        if (depositRepository.markReleasedIfLocked(deposit.getId()) != 1) {
            return false;
        }
        Wallet wallet = walletService.lockWallet(deposit.getBidderId());
        String reason = finished ? "phiên đã kết thúc" : "phiên đã bị hủy";
        wallet.setCoinBalance(nz(wallet.getCoinBalance()).add(deposit.getAmount()));
        walletRepository.save(wallet);
        record(
            wallet.getId(),
            deposit,
            WalletService.TYPE_DEPOSIT_RELEASE,
            "Hoàn tiền cọc phiên #AUC-" + auction.getId() + " (" + reason + ")"
        );
        return true;
    }

    private Long winnerOf(Long auctionId) {
        return auctionResultRepository
            .findById(auctionId)
            .map(AuctionResult::getWinningBidId)
            .flatMap(bidRepository::findById)
            .map(Bid::getBidderId)
            .orElse(null);
    }

    private void record(Long walletId, Deposit deposit, String type, String description) {
        WalletTransaction tx = new WalletTransaction();
        tx.setWalletId(walletId);
        tx.setDepositId(deposit.getId());
        tx.setTransactionType(type);
        tx.setAmount(deposit.getAmount());
        tx.setStatus(WalletService.STATUS_SUCCESS);
        tx.setDescription(description);
        transactionRepository.save(tx);
    }

    // ------------------------------------------------------------------ WAL-07 Các khoản cọc của tôi

    public Map<String, Object> getMyDepositSummary() {
        User user = walletService.getCurrentUser();
        Map<String, Object> data = new LinkedHashMap<>();
        for (String status : List.of(DEPOSIT_LOCKED, DEPOSIT_RELEASED, DEPOSIT_DEDUCTED)) {
            Map<String, Object> s = new LinkedHashMap<>();
            List<String> statuses = STATUS_GROUPS.get(status);
            s.put("count", depositRepository.countByBidderIdAndStatusIn(user.getId(), statuses));
            s.put("amount", nz(depositRepository.sumAmountByBidderIdAndStatusIn(user.getId(), statuses)));
            data.put(status, s);
        }
        return data;
    }

    public PageResponseDTO<Map<String, Object>> listMyDeposits(String status, int page, int size) {
        User user = walletService.getCurrentUser();
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 10 : Math.min(size, 100);
        PageRequest pageable = PageRequest.of(safePage, safeSize);
        Page<Deposit> result =
            StringUtils.isBlank(status) || "ALL".equalsIgnoreCase(status)
                ? depositRepository.findByBidderIdOrderByIdDesc(user.getId(), pageable)
                : depositRepository.findByBidderIdAndStatusInOrderByIdDesc(user.getId(), statusGroup(status), pageable);
        return new PageResponseDTO<>(toDepositItems(result.getContent(), false), result.getTotalElements(), safePage, safeSize);
    }

    public Map<String, Object> getMyDeposit(Long depositId) {
        User user = walletService.getCurrentUser();
        Deposit deposit = depositRepository
            .findById(depositId)
            .filter(d -> user.getId().equals(d.getBidderId()))
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khoản cọc"));
        return toDepositItems(List.of(deposit), true).get(0);
    }

    private List<Map<String, Object>> toDepositItems(List<Deposit> deposits, boolean withHistory) {
        if (deposits.isEmpty()) {
            return List.of();
        }
        Map<Long, Auction> auctionById = auctionRepository
            .findAllById(deposits.stream().map(Deposit::getAuctionId).collect(Collectors.toSet()))
            .stream()
            .collect(Collectors.toMap(Auction::getId, Function.identity()));
        Set<Long> productIds = auctionById
            .values()
            .stream()
            .map(Auction::getProductId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Map<Long, String> imageByProduct = new HashMap<>();
        (productIds.isEmpty() ? List.<ProductImage>of() : productImageRepository.findByProductIdInOrderByIdAsc(productIds)).forEach(i ->
            imageByProduct.putIfAbsent(i.getProductId(), i.getImageUrl())
        );
        Map<Long, List<WalletTransaction>> txByDeposit = transactionRepository
            .findByDepositIdInOrderByCreatedAtAscIdAsc(deposits.stream().map(Deposit::getId).toList())
            .stream()
            .collect(Collectors.groupingBy(WalletTransaction::getDepositId));

        List<Map<String, Object>> items = new ArrayList<>();
        for (Deposit d : deposits) {
            Auction a = auctionById.get(d.getAuctionId());
            List<WalletTransaction> txs = txByDeposit.getOrDefault(d.getId(), List.of());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("depositId", d.getId());
            item.put("auctionId", d.getAuctionId());
            item.put("amount", d.getAmount());
            item.put("status", d.getStatus());
            item.put(
                "lockedAt",
                txs
                    .stream()
                    .filter(t -> WalletService.TYPE_DEPOSIT_LOCK.equals(t.getTransactionType()))
                    .map(WalletTransaction::getCreatedAt)
                    .findFirst()
                    .orElse(null)
            );
            item.put(
                "settledAt",
                txs
                    .stream()
                    .filter(t -> !WalletService.TYPE_DEPOSIT_LOCK.equals(t.getTransactionType()))
                    .map(WalletTransaction::getCreatedAt)
                    .reduce((x, y) -> y)
                    .orElse(null)
            );
            if (a != null) {
                Product p = a.getProduct();
                item.put("auctionStatus", "ENDED".equals(a.getStatus()) ? "FINISHED" : a.getStatus());
                item.put("startAt", a.getStartAt());
                item.put("endAt", a.getEndAt());
                item.put("startingPrice", a.getStartingPrice());
                item.put("productId", a.getProductId());
                item.put("productName", p != null ? ProductInfoFormat.parse(p.getProductInformation()).name() : null);
                item.put("imageUrl", imageByProduct.get(a.getProductId()));
                item.put("isWinner", FINISHED_STATUSES.contains(a.getStatus()) && Objects.equals(winnerOf(a.getId()), d.getBidderId()));
            }
            if (withHistory) {
                item.put("history", walletService.toTransactionItems(txs));
            }
            items.add(item);
        }
        return items;
    }

    // ------------------------------------------------------------------ Helpers

    private static List<String> statusGroup(String status) {
        String key = status.trim().toUpperCase(Locale.ROOT);
        return STATUS_GROUPS.getOrDefault(key, List.of(key));
    }

    private Auction findAuction(Long auctionId) {
        return auctionRepository.findById(auctionId).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));
    }

    private static boolean isOwnAuction(Auction auction, Long userId) {
        Product product = auction.getProduct();
        return product != null && Objects.equals(product.getSellerId(), userId);
    }
}
