package com.training.demo.repository;

import com.training.demo.entity.Order;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OrderRepository extends JpaRepository<Order, Long> {

    // ⚠️ ANTI-PATTERN : findAll() sans pagination sur 200 000 lignes
    // Chargement de toutes les commandes en mémoire + N requêtes product + N requêtes customer
    List<Order> findAll();

    Page<Order> findAll(Pageable pageable);

    List<Order> findByCustomerId(Long customerId);

    List<Order> findByStatus(String status);
}
