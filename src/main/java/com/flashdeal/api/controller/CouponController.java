package com.flashdeal.api.controller;

import com.flashdeal.api.dto.CouponCreateRequest;
import com.flashdeal.api.dto.CouponIssueRequest;
import com.flashdeal.api.dto.CouponIssueResponse;
import com.flashdeal.api.dto.CouponResponse;
import com.flashdeal.api.service.CouponService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/coupons")
@RequiredArgsConstructor
public class CouponController {

    private final CouponService couponService;

    @PostMapping
    public ResponseEntity<CouponResponse> createCoupon(@Valid @RequestBody CouponCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(couponService.createCoupon(request));
    }

    @PostMapping("/{couponId}/issue")
    public ResponseEntity<CouponIssueResponse> issueCoupon(
            @PathVariable Long couponId,
            @RequestParam(defaultValue = "v1") String strategy,
            @Valid @RequestBody CouponIssueRequest request
    ) {
        return ResponseEntity.ok(couponService.issueCoupon(couponId, request.userId(), strategy));
    }
}