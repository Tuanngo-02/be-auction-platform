package com.auction.system.service;

import static com.auction.system.service.WalletService.bad;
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
import org.springframework.transaction.annotation.Transactional;

/**
 * Đặt cọc tham gia phiên đấu giá (UC-AUT-BID-03/04/13, WAL-07).
 * <ul>
 *   <li>Đăng ký + đặt cọc: khóa {@link #DEPOSIT_RATE} giá khởi điểm từ số dư khả dụng, tạo AuctionParticipation, Deposit LOCKED
 *   và giao dịch DEPOSIT_LOCK.</li>
 *   <li>Hủy đăng ký: chỉ khi phiên chưa bắt đầu và chưa đặt giá; hoàn cọc (DEPOSIT_RELEASE).</li>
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
    public static final String DEPOSIT_DEDUCTED = "DEDUCTED";
    public static final String PARTICIPATION_ELIGIBLE = "ELIGIBLE";
    public static final String PARTICIPATION_WITHDRAWN = "WITHDRAWN";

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

    public AuctionDepositService(
        WalletService walletService,
        WalletRepository walletRepository,
        WalletTransactionRepository transactionRepository,
        DepositRepository depositRepository,
        AuctionRepository auctionRepository,
        AuctionParticipationRepository participationRepository,
        AuctionResultRepository auctionResultRepository,
        BidRepository bidRepository,
        ProductImageRepository productImageRepository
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
    }

    public static BigDecimal requiredDeposit(Auction auction) {
        return nz(auction.getStartingPrice())
            .multiply(DEPOSIT_RATE)
            .setScale(0, RoundingMode.CEILING)
            .setScale(2, RoundingMode.UNNECESSARY);
    }

    // ------------------------------------------------------------------ Trạng thái cọc của tôi trong một phiên

    @Transactional
    public Map<String, Object> getMyAuctionDeposit(Long auctionId) {
        User user = walletService.getCurrentUser();
        Auction auction = findAuction(auctionId);
        Wallet wallet = walletService.getOrCreateWallet(user.getId());
        Optional<Deposit> latest = depositRepository.findFirstByAuctionIdAndBidderIdOrderByIdDesc(auctionId, user.getId());
        boolean locked = latest.map(d -> DEPOSIT_LOCKED.equals(d.getStatus())).orElse(false);
        boolean own = isOwnAuction(auction, user.getId());
        BigDecimal required = requiredDeposit(auction);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("auctionId", auction.getId());
        data.put("auctionStatus", auction.getStatus());
        data.put("depositRate", DEPOSIT_RATE);
        data.put("requiredAmount", required);
        data.put("registered", locked);
        data.put("depositId", latest.map(Deposit::getId).orElse(null));
        data.put("depositStatus", latest.map(Deposit::getStatus).orElse(null));
        data.put("depositAmount", latest.map(Deposit::getAmount).orElse(null));
        data.put("availableBalance", nz(wallet.getCoinBalance()));
        data.put("ownAuction", own);
        String reason = null;
        if (own) {
            reason = "Bạn là người bán của phiên này";
        } else if (!OPEN_FOR_DEPOSIT.contains(auction.getStatus())) {
            reason = "Phiên không còn nhận đăng ký";
        } else if (!locked && nz(wallet.getCoinBalance()).compareTo(required) < 0) {
            reason = "Số dư khả dụng không đủ để đặt cọc";
        }
        data.put("canDeposit", !locked && reason == null);
        data.put("canCancel", locked && canCancel(auction, user.getId()));
        data.put("reason", reason);
        return data;
    }

    // ------------------------------------------------------------------ Đăng ký + đặt cọc

    @Transactional
    public Map<String, Object> placeDeposit(Long auctionId) {
        User user = walletService.getCurrentUser();
        Auction auction = auctionRepository
            .findByIdForUpdate(auctionId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));
        if (isOwnAuction(auction, user.getId())) {
            throw bad("Người bán không thể đặt cọc phiên của chính mình", "ownauction");
        }
        if (!OPEN_FOR_DEPOSIT.contains(auction.getStatus())) {
            throw bad("Phiên không còn nhận đăng ký đặt cọc", "auctionclosed");
        }
        if (depositRepository.findFirstByAuctionIdAndBidderIdAndStatus(auctionId, user.getId(), DEPOSIT_LOCKED).isPresent()) {
            throw bad("Bạn đã đặt cọc cho phiên này", "alreadydeposited");
        }
        BigDecimal amount = requiredDeposit(auction);
        Wallet wallet = walletService.lockWallet(user.getId());
        if (nz(wallet.getCoinBalance()).compareTo(amount) < 0) {
            throw bad("Số dư khả dụng không đủ, cần " + money(amount) + " để đặt cọc", "insufficientbalance");
        }

        AuctionParticipation participation = participationRepository
            .findById(new AuctionParticipationId(auctionId, user.getId()))
            .orElseGet(() -> {
                AuctionParticipation p = new AuctionParticipation();
                p.setAuctionId(auctionId);
                p.setBidderId(user.getId());
                return p;
            });
        participation.setEligibilityStatus(PARTICIPATION_ELIGIBLE);
        participationRepository.saveAndFlush(participation);

        wallet.setCoinBalance(wallet.getCoinBalance().subtract(amount));
        walletRepository.save(wallet);

        Deposit deposit = new Deposit();
        deposit.setAuctionId(auctionId);
        deposit.setBidderId(user.getId());
        deposit.setAmount(amount);
        deposit.setStatus(DEPOSIT_LOCKED);
        deposit = depositRepository.save(deposit);

        record(wallet.getId(), deposit, WalletService.TYPE_DEPOSIT_LOCK, "Khóa tiền cọc phiên #AUC-" + auctionId);
        walletService.notifyQuietly(user.getId(), "Đã khóa " + money(amount) + " tiền cọc để tham gia phiên #AUC-" + auctionId + ".");
        return getMyAuctionDeposit(auctionId);
    }

    @Transactional
    public Map<String, Object> cancelRegistration(Long auctionId) {
        User user = walletService.getCurrentUser();
        Auction auction = auctionRepository
            .findByIdForUpdate(auctionId)
            .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));
        Deposit deposit = depositRepository
            .findFirstByAuctionIdAndBidderIdAndStatus(auctionId, user.getId(), DEPOSIT_LOCKED)
            .orElseThrow(() -> bad("Bạn chưa đăng ký đặt cọc phiên này", "notregistered"));
        if (!canCancel(auction, user.getId())) {
            throw bad("Chỉ hủy đăng ký khi phiên chưa bắt đầu và bạn chưa đặt giá", "cancelnotallowed");
        }
        Wallet wallet = walletService.lockWallet(user.getId());
        release(wallet, deposit, "Hoàn tiền cọc do hủy đăng ký phiên #AUC-" + auctionId);
        participationRepository.findById(new AuctionParticipationId(auctionId, user.getId())).ifPresent(p -> {
            p.setEligibilityStatus(PARTICIPATION_WITHDRAWN);
            participationRepository.save(p);
        });
        walletService.notifyQuietly(
            user.getId(),
            "Đã hủy đăng ký phiên #AUC-" + auctionId + ", hoàn " + money(deposit.getAmount()) + " về ví."
        );
        return getMyAuctionDeposit(auctionId);
    }

    private boolean canCancel(Auction auction, Long userId) {
        boolean notStarted =
            "SCHEDULED".equals(auction.getStatus()) && (auction.getStartAt() == null || auction.getStartAt().isAfter(Instant.now()));
        return notStarted && !bidRepository.existsByAuctionIdAndBidderId(auction.getId(), userId);
    }

    // ------------------------------------------------------------------ Hoàn cọc tự động sau khi phiên đóng

    @Scheduled(fixedDelayString = "${application.wallet.release-interval-ms:60000}", initialDelay = 30000)
    @Transactional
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
            if (FINISHED_STATUSES.contains(auction.getStatus()) && Objects.equals(winnerOf(auction.getId()), deposit.getBidderId())) {
                continue; // Cọc của người thắng được giữ để khấu trừ khi thanh toán.
            }
            Wallet wallet = walletService.lockWallet(deposit.getBidderId());
            String reason = FINISHED_STATUSES.contains(auction.getStatus()) ? "phiên đã kết thúc" : "phiên đã bị hủy";
            release(wallet, deposit, "Hoàn tiền cọc phiên #AUC-" + auction.getId() + " (" + reason + ")");
            walletService.notifyQuietly(
                deposit.getBidderId(),
                "Đã hoàn " + money(deposit.getAmount()) + " tiền cọc phiên #AUC-" + auction.getId() + " về ví do " + reason + "."
            );
            released++;
        }
        if (released > 0) {
            LOG.info("Released {} auction deposits", released);
        }
    }

    private Long winnerOf(Long auctionId) {
        return auctionResultRepository
            .findById(auctionId)
            .map(AuctionResult::getWinningBidId)
            .flatMap(bidRepository::findById)
            .map(Bid::getBidderId)
            .orElse(null);
    }

    private void release(Wallet wallet, Deposit deposit, String description) {
        deposit.setStatus(DEPOSIT_RELEASED);
        depositRepository.save(deposit);
        wallet.setCoinBalance(nz(wallet.getCoinBalance()).add(deposit.getAmount()));
        walletRepository.save(wallet);
        record(wallet.getId(), deposit, WalletService.TYPE_DEPOSIT_RELEASE, description);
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
            s.put("count", depositRepository.countByBidderIdAndStatus(user.getId(), status));
            s.put("amount", nz(depositRepository.sumAmountByBidderIdAndStatus(user.getId(), status)));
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
                : depositRepository.findByBidderIdAndStatusOrderByIdDesc(user.getId(), status.trim().toUpperCase(Locale.ROOT), pageable);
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

    private Auction findAuction(Long auctionId) {
        return auctionRepository.findById(auctionId).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy phiên đấu giá"));
    }

    private static boolean isOwnAuction(Auction auction, Long userId) {
        Product product = auction.getProduct();
        return product != null && Objects.equals(product.getSellerId(), userId);
    }
}
