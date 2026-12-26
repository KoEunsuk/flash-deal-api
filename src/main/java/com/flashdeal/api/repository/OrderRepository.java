package com.flashdeal.api.repository;

import com.flashdeal.api.domain.Order;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderRepository extends JpaRepository<Order, Long> {
    long countByProductId(Long productId);
}