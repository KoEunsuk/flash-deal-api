package com.flashdeal.api.repository;

import com.flashdeal.api.domain.Coupon;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface CouponRepository extends JpaRepository<Coupon, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Coupon c where c.id = :id")
    Optional<Coupon> findByIdWithPessimisticLock(@Param("id") Long id);

    @Modifying
    @Query("update Coupon c " +
            "set c.issuedQuantity = c.issuedQuantity + 1, c.version = c.version + 1 " +
            "where c.id = :id and c.issuedQuantity < c.totalQuantity")
    int incrementIssuedQuantity(@Param("id") Long id);
}