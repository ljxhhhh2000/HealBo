package com.healbo.support;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HandoffTicketRepository extends JpaRepository<HandoffTicket, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    java.util.Optional<HandoffTicket> findLockedById(Long id);

    List<HandoffTicket> findAllByOrderByCreatedAtDescIdDesc();
}
