package com.auction.system.repository;

import com.auction.system.domain.Complaint;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ComplaintRepository extends JpaRepository<Complaint, Long> {
    List<Complaint> findByRequesterIdOrderByCreatedAtDescIdDesc(Long requesterId);
}
