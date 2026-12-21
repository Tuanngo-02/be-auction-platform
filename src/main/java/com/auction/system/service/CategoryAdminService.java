package com.auction.system.service;

import com.auction.system.domain.AuditLog;
import com.auction.system.domain.Category;
import com.auction.system.domain.User;
import com.auction.system.repository.AuditLogRepository;
import com.auction.system.repository.CategoryRepository;
import com.auction.system.repository.ProductRepository;
import com.auction.system.repository.UserRepository;
import com.auction.system.security.SecurityUtils;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Quản lý danh mục sản phẩm cho Auction Admin (thêm / đổi tên / xóa).
 * <p>
 * Ảnh hưởng tới các module gợi ý:
 * <ul>
 *     <li>Vector nội dung của sản phẩm và của sở thích người dùng có tên danh mục trong {@code source_hash}, nên job
 *     đồng bộ embedding tự sinh lại khi đổi tên (không cần làm gì ở đây).</li>
 *     <li>Bảng liên kết danh mục ({@link CategoryAffinityService}) giữ tên danh mục trong RAM/Redis: tính lại ngay sau
 *     khi commit.</li>
 *     <li>Xóa danh mục: bỏ id khỏi sở thích của người dùng ({@link UserInterestService#removeCategoryFromAll}).</li>
 * </ul>
 * Không cho xóa danh mục còn sản phẩm (kể cả sản phẩm nháp hay bị từ chối) để không làm hỏng dữ liệu cũ.
 */
@Service
@Transactional
public class CategoryAdminService {

    private static final Logger LOG = LoggerFactory.getLogger(CategoryAdminService.class);
    private static final String ENTITY_NAME = "category";
    static final int MIN_NAME_LENGTH = 2;
    static final int MAX_NAME_LENGTH = 150;

    public record AdminCategory(Long categoryId, String categoryName, long productCount) {}

    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final AuditLogRepository auditLogRepository;
    private final UserInterestService userInterestService;
    private final CategoryAffinityService categoryAffinityService;

    public CategoryAdminService(
        CategoryRepository categoryRepository,
        ProductRepository productRepository,
        UserRepository userRepository,
        AuditLogRepository auditLogRepository,
        UserInterestService userInterestService,
        CategoryAffinityService categoryAffinityService
    ) {
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
        this.auditLogRepository = auditLogRepository;
        this.userInterestService = userInterestService;
        this.categoryAffinityService = categoryAffinityService;
    }

    @Transactional(readOnly = true)
    public List<AdminCategory> list() {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : productRepository.countGroupByCategory()) {
            counts.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
        }
        return categoryRepository
            .findAll(Sort.by(Sort.Direction.ASC, "id"))
            .stream()
            .map(c -> new AdminCategory(c.getId(), c.getCategoryName(), counts.getOrDefault(c.getId(), 0L)))
            .toList();
    }

    public AdminCategory create(String rawName) {
        String name = normalizeName(rawName);
        ensureNameAvailable(name, null);
        Category category = new Category();
        category.setCategoryName(name);
        Category saved = saveAndFlush(category);
        audit("CATEGORY_CREATE#" + saved.getId(), name);
        refreshRecommendationsAfterCommit();
        return new AdminCategory(saved.getId(), saved.getCategoryName(), 0L);
    }

    public AdminCategory update(Long id, String rawName) {
        Category category = findCategory(id);
        String name = normalizeName(rawName);
        String oldName = category.getCategoryName();
        if (!name.equals(oldName)) {
            ensureNameAvailable(name, id);
            category.setCategoryName(name);
            saveAndFlush(category);
            audit("CATEGORY_RENAME#" + id, oldName + " -> " + name);
            refreshRecommendationsAfterCommit();
        }
        return new AdminCategory(category.getId(), category.getCategoryName(), productRepository.countByCategoryId(id));
    }

    public void delete(Long id) {
        Category category = findCategory(id);
        long productCount = productRepository.countByCategoryId(id);
        if (productCount > 0) {
            throw new BadRequestServiceException(
                "Không thể xóa danh mục đang có " + productCount + " sản phẩm. Hãy chuyển sản phẩm sang danh mục khác trước.",
                ENTITY_NAME,
                "categoryinuse"
            );
        }
        int usersUpdated = userInterestService.removeCategoryFromAll(id);
        categoryRepository.delete(category);
        categoryRepository.flush();
        audit("CATEGORY_DELETE#" + id, category.getCategoryName());
        LOG.info("Đã xóa danh mục #{} ({}), cập nhật sở thích của {} người dùng", id, category.getCategoryName(), usersUpdated);
        refreshRecommendationsAfterCommit();
    }

    // ------------------------------------------------------------------ Helpers

    static String normalizeName(String rawName) {
        String name = StringUtils.normalizeSpace(rawName);
        if (StringUtils.isEmpty(name)) {
            throw new BadRequestServiceException("Tên danh mục không được để trống", ENTITY_NAME, "categorynamerequired");
        }
        if (name.length() < MIN_NAME_LENGTH || name.length() > MAX_NAME_LENGTH) {
            throw new BadRequestServiceException(
                "Tên danh mục phải từ " + MIN_NAME_LENGTH + " đến " + MAX_NAME_LENGTH + " ký tự",
                ENTITY_NAME,
                "invalidcategoryname"
            );
        }
        return name;
    }

    private void ensureNameAvailable(String name, Long selfId) {
        categoryRepository
            .findFirstByCategoryNameIgnoreCase(name)
            .filter(existing -> !existing.getId().equals(selfId))
            .ifPresent(existing -> {
                throw new BadRequestServiceException(
                    "Danh mục \"" + existing.getCategoryName() + "\" đã tồn tại",
                    ENTITY_NAME,
                    "categorynameexists"
                );
            });
    }

    private Category saveAndFlush(Category category) {
        try {
            return categoryRepository.saveAndFlush(category);
        } catch (DataIntegrityViolationException e) {
            // Hai admin tạo cùng tên một lúc: ràng buộc ux_category_name chặn bản ghi thứ hai.
            throw new BadRequestServiceException(
                "Danh mục \"" + category.getCategoryName() + "\" đã tồn tại",
                ENTITY_NAME,
                "categorynameexists"
            );
        }
    }

    private Category findCategory(Long id) {
        return categoryRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy danh mục #" + id));
    }

    private void audit(String action, String detail) {
        String login = SecurityUtils.getCurrentUserLogin().orElseThrow(() -> new AccessDeniedException("Bạn chưa đăng nhập"));
        Long actorId = userRepository.findOneByLogin(login).map(User::getId).orElse(null);
        AuditLog log = new AuditLog();
        log.setActorId(actorId);
        log.setAction(StringUtils.abbreviate(action + ": " + detail, 255));
        log.setActionTime(Instant.now());
        auditLogRepository.save(log);
    }

    /** Tính lại bảng liên kết danh mục sau khi commit để tên mới / danh mục đã xóa hiện ngay ở phần gợi ý. */
    private void refreshRecommendationsAfterCommit() {
        Runnable refresh = () -> {
            categoryAffinityService.clear();
            categoryAffinityService.refresh();
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        refresh.run();
                    }
                }
            );
        } else {
            refresh.run();
        }
    }
}
