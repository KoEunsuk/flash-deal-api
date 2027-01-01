package com.flashdeal.api;

import com.flashdeal.api.domain.Coupon;
import com.flashdeal.api.domain.Product;
import com.flashdeal.api.domain.UserCoupon;
import com.flashdeal.api.domain.UserCouponStatus;
import com.flashdeal.api.dto.CouponIssueResponse;
import com.flashdeal.api.dto.OrderCreateRequest;
import com.flashdeal.api.repository.CouponRepository;
import com.flashdeal.api.repository.OrderRepository;
import com.flashdeal.api.repository.ProductRepository;
import com.flashdeal.api.repository.UserCouponRepository;
import com.flashdeal.api.service.CouponService;
import com.flashdeal.api.service.OrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class CompoundOrderConcurrencyTest {

    @Autowired private CouponService couponService;
    @Autowired private OrderService orderService;
    @Autowired private CouponRepository couponRepository;
    @Autowired private UserCouponRepository userCouponRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private OrderRepository orderRepository;

    @AfterEach
    void tearDown() {
        orderRepository.deleteAllInBatch();
        userCouponRepository.deleteAllInBatch();
        productRepository.deleteAllInBatch();
        couponRepository.deleteAllInBatch();
    }

    @ParameterizedTest(name = "[{0}] 동일 쿠폰을 서로 다른 상품 A·B에 10회 동시 사용 시 1건만 성공·재고 누수 0건")
    @ValueSource(strings = {"v2", "v3", "v4"})
    @DisplayName("복합 경합: 동일 userCoupon 동시 주문 중복 사용 차단 및 실패 트랜잭션 재고 롤백 검증")
    void preventDuplicateCouponUseAcrossDifferentProducts(String strategy) throws InterruptedException {
        Product productA = productRepository.save(new Product("기계식 키보드 A", 100_000, 50));
        Product productB = productRepository.save(new Product("무선 마우스 B", 50_000, 50));
        Coupon coupon = couponRepository.save(new Coupon("5,000원 할인 쿠폰", 10, 5000));

        long userId = 1L;
        CouponIssueResponse issued = couponService.issueCoupon(coupon.getId(), userId, "v2");
        Long userCouponId = issued.userCouponId();

        int concurrentRequests = 10;
        ExecutorService executor = Executors.newFixedThreadPool(concurrentRequests);
        CountDownLatch ready = new CountDownLatch(concurrentRequests);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(concurrentRequests);

        AtomicInteger success = new AtomicInteger();
        AtomicInteger blocked = new AtomicInteger();
        AtomicInteger otherFail = new AtomicInteger();
        AtomicReference<String> sampleOtherError = new AtomicReference<>();

        try {
            for (int i = 0; i < concurrentRequests; i++) {
                Long targetProductId = (i % 2 == 0) ? productA.getId() : productB.getId();
                executor.submit(() -> {
                    try {
                        ready.countDown();
                        start.await();
                        orderService.createOrder(
                                new OrderCreateRequest(userId, targetProductId, userCouponId, 1),
                                strategy
                        );
                        success.incrementAndGet();
                    } catch (IllegalStateException e) {
                        blocked.incrementAndGet();
                    } catch (Exception e) {
                        otherFail.incrementAndGet();
                        sampleOtherError.compareAndSet(null, e.getClass().getSimpleName() + ": " + e.getMessage());
                    } finally {
                        done.countDown();
                    }
                });
            }

            ready.await();
            start.countDown();
            if (!done.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("30초 내에 복합 경합 테스트가 완료되지 않았습니다. strategy=" + strategy);
            }
        } finally {
            executor.shutdown();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        }

        Product updatedA = productRepository.findById(productA.getId()).orElseThrow();
        Product updatedB = productRepository.findById(productB.getId()).orElseThrow();
        UserCoupon updatedUserCoupon = userCouponRepository.findById(userCouponId).orElseThrow();

        // 변경 후 (이번 테스트 대상 상품 A·B의 주문 행만 집계)
        long totalOrders = orderRepository.countByProductId(productA.getId())
                + orderRepository.countByProductId(productB.getId());

        int totalRemainingStock = updatedA.getStockQuantity() + updatedB.getStockQuantity();

        System.out.printf("=========== [%s 동일 쿠폰 복합 경합 결과] ===========%n", strategy);
        System.out.printf("성공: %d / 중복사용 차단: %d / 기타 예외: %d%n",
                success.get(), blocked.get(), otherFail.get());
        if (sampleOtherError.get() != null) {
            System.out.printf("기타 예외 샘플: %s%n", sampleOtherError.get());
        }
        System.out.printf("총 주문 행: %d / 남은 합산 재고(기대 99): %d (A=%d, B=%d) / 쿠폰상태: %s%n",
                totalOrders, totalRemainingStock, updatedA.getStockQuantity(), updatedB.getStockQuantity(),
                updatedUserCoupon.getStatus());
        System.out.println("====================================================");

        assertThat(success.get()).isEqualTo(1);
        assertThat(blocked.get()).isEqualTo(concurrentRequests - 1);
        assertThat(otherFail.get()).isZero();
        assertThat(totalOrders).isEqualTo(1);
        assertThat(totalRemainingStock).isEqualTo(99);
        assertThat(updatedUserCoupon.getStatus()).isEqualTo(UserCouponStatus.USED);
    }
}