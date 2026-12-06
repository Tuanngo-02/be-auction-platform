package com.auction.system.repository;

import com.auction.system.domain.Complaint;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ComplaintRepository extends JpaRepository<Complaint, Long> {
    List<Complaint> findByRequesterIdOrderByCreatedAtDescIdDesc(Long requesterId);

    List<Complaint> findBySupportAdminId(Long supportAdminId);

    /**
     * Tiếp nhận khiếu nại nguyên tử: chỉ cập nhật khi chưa có người phụ trách (hoặc đã là chính {@code adminId}).
     * Trả về số dòng cập nhật (0 = đã bị quản trị viên khác tiếp nhận trước).
     */
    @Modifying(flushAutomatically = true)
    @Query(
        "UPDATE Complaint c SET c.supportAdminId = :adminId WHERE c.id = :id AND (c.supportAdminId IS NULL OR c.supportAdminId = :adminId)"
    )
    int claim(@Param("id") Long id, @Param("adminId") Long adminId);
}
