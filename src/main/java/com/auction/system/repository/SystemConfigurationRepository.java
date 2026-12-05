package com.auction.system.repository;

import com.auction.system.domain.SystemConfiguration;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface SystemConfigurationRepository extends JpaRepository<SystemConfiguration, String> {
    List<SystemConfiguration> findByConfigKeyIn(Collection<String> keys);
}
