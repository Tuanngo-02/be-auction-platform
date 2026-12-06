package com.auction.system.repository;

import com.auction.system.domain.Notification;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface NotificationRepository extends JpaRepository<Notification, Long>, JpaSpecificationExecutor<Notification> {
    Optional<Notification> findByIdAndRecipientId(Long id, Long recipientId);

    long countByRecipientIdAndIsReadFalse(Long recipientId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Notification n set n.isRead = true where n.recipientId = :recipientId and n.isRead = false")
    int markAllAsReadByRecipientId(@Param("recipientId") Long recipientId);

    List<Notification> findByRecipientIdAndIsReadFalseAndContentStartingWith(Long recipientId, String contentPrefix);

    List<Notification> findByRecipientIdAndContentStartingWithOrderByCreatedAtAscIdAsc(Long recipientId, String contentPrefix);

    List<Notification> findByContentStartingWithOrderByCreatedAtAscIdAsc(String contentPrefix);
}
