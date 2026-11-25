package com.healbo.support;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HandoffTicketRepository extends JpaRepository<HandoffTicket, Long> {
    List<HandoffTicket> findAllByOrderByCreatedAtDescIdDesc();
}
