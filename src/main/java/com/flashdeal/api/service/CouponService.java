package com.flashdeal.api.service;

import com.flashdeal.api.domain.Coupon;
import com.flashdeal.api.dto.CouponCreateRequest;
import com.flashdeal.api.dto.CouponIssueResponse;
import com.flashdeal.api.dto.CouponResponse;
import com.flashdeal.api.repository.CouponRepository;
import com.flashdeal.api.service.strategy.CouponIssueStrategy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class CouponService {

    private final CouponRepository couponRepository;
    private final Map<String, CouponIssueStrategy> strategyMap;

    public CouponService(CouponRepository couponRepository, List<CouponIssueStrategy> strategies) {
        this.couponRepository = couponRepository;
        this.strategyMap = strategies.stream()
                .collect(Collectors.toMap(CouponIssueStrategy::getStrategy, Function.identity()));
    }

    @Transactional
    public CouponResponse createCoupon(CouponCreateRequest request) {
        Coupon saved = couponRepository.save(
                new Coupon(request.name(), request.totalQuantity(), request.discountAmount())
        );
        return CouponResponse.from(saved);
    }

    public CouponIssueResponse issueCoupon(Long couponId, Long userId, String strategy) {
        CouponIssueStrategy selected = strategyMap.get(strategy);
        if (selected == null) {
            throw new IllegalArgumentException("지원하지 않는 전략입니다: " + strategy);
        }
        return selected.issue(couponId, userId);
    }
}