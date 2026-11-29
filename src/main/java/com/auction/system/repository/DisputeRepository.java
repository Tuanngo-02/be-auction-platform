package com.auction.system.repository;

import com.auction.system.domain.Dispute;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface DisputeRepository extends JpaRepository<Dispute, Long> {
    List<Dispute> findByComplaintIdInOrderByCreatedAtDescIdDesc(Collection<Long> complaintIds);

    Optional<Dispute> findTopByComplaintIdOrderByCreatedAtDescIdDesc(Long complaintId);
}
