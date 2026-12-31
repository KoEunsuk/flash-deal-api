package com.flashdeal.api;

import com.flashdeal.api.domain.Coupon;
import com.flashdeal.api.dto.CouponCreateRequest;
import com.flashdeal.api.dto.CouponResponse;
import com.flashdeal.api.repository.CouponRepository;
import com.flashdeal.api.repository.OrderRepository;
import com.flashdeal.api.repository.ProductRepository;
import com.flashdeal.api.repository.UserCouponRepository;
import com.flashdeal.api.service.CouponService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class V5RedisCompensationTest {

    @Autowired private CouponService couponService;
    @Autowired private CouponRepository couponRepository;
    @Autowired private UserCouponRepository userCouponRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private StringRedisTemplate stringRedisTemplate;

    @AfterEach
    void tearDown() {
        orderRepository.deleteAllInBatch();
        userCouponRepository.deleteAllInBatch();
        productRepository.deleteAllInBatch();
        couponRepository.deleteAllInBatch();

        Set<String> keys = stringRedisTemplate.keys("coupon:*");
        if (keys != null && !keys.isEmpty()) {
            stringRedisTemplate.delete(keys);
        }
    }

    @Test
    @DisplayName("[v5 보상 롤백] Redis 당첨 후 DB 저장 실패 시 Redis Set의 userId를 SREM으로 복구")
    void rollbackRedisSlotWhenDbPersistFails() {
        // 1. 총량 1매 쿠폰 생성 후 v2로 DB에서만 미리 소진 (Redis users Set은 비어있는 불일치 상황 유도)
        CouponResponse created = couponService.createCoupon(new CouponCreateRequest("보상 롤백 쿠폰", 1, 1000));
        Long couponId = created.id();
        couponService.issueCoupon(couponId, 1L, "v2");

        String usersKey = "coupon:" + couponId + ":users";

        // 2. v5로 신규 유저(2L) 요청: Redis Lua는 당첨 처리 후 DB에서 소진 예외 발생 -> SREM 보상 실행
        assertThatThrownBy(() -> couponService.issueCoupon(couponId, 2L, "v5"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("소진");

        // 3. Redis Set에서 2L이 정상 제거되어 누수되지 않았는지 확인
        Boolean isMember = stringRedisTemplate.opsForSet().isMember(usersKey, "2");
        Long setSize = stringRedisTemplate.opsForSet().size(usersKey);

        System.out.printf("[v5 SREM 보상 롤백] Redis isMember(2)=%s / Set 크기=%d%n", isMember, setSize);
        assertThat(isMember).isFalse();
        assertThat(setSize).isZero();
    }

    @Test
    @DisplayName("[v5 중복 제약 유지] DB UNIQUE(1062) 위반 시에는 SREM하지 않고 Redis 캐시를 보정해 재요청 차단")
    void keepRedisMemberWhenDbUniqueConstraintViolated() {
        // 1. 총량 10매 쿠폰 생성 후 v2로 userId=1L 미리 발급 (Redis users Set은 비어있는 상황)
        CouponResponse created = couponService.createCoupon(new CouponCreateRequest("중복 보정 쿠폰", 10, 1000));
        Long couponId = created.id();
        couponService.issueCoupon(couponId, 1L, "v2");

        String usersKey = "coupon:" + couponId + ":users";

        // 2. v5로 동일 유저(1L) 1차 요청: DB UNIQUE 위반 발생, Redis Set에는 1L 유지
        assertThatThrownBy(() -> couponService.issueCoupon(couponId, 1L, "v5"))
                .isInstanceOf(DataIntegrityViolationException.class);

        Coupon afterFirstAttempt = couponRepository.findById(couponId).orElseThrow();
        assertThat(afterFirstAttempt.getIssuedQuantity()).isEqualTo(1);
        assertThat(stringRedisTemplate.opsForSet().isMember(usersKey, "1")).isTrue();

        // 3. 직후 같은 유저(1L) 2차 요청: DB까지 가지 않고 Redis Lua에서 즉시 중복 차단
        assertThatThrownBy(() -> couponService.issueCoupon(couponId, 1L, "v5"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("이미 발급");

        System.out.println("[v5 DB UNIQUE 보정] 1차 DB 차단 후 Redis Set 유지 -> 2차 요청 Redis 즉시 차단 확인");
    }
}