package com.flashdeal.api.service.strategy;

import com.flashdeal.api.domain.Order;
import com.flashdeal.api.domain.Product;
import com.flashdeal.api.domain.UserCoupon;
import com.flashdeal.api.dto.OrderCreateRequest;
import com.flashdeal.api.dto.OrderResponse;
import com.flashdeal.api.repository.OrderRepository;
import com.flashdeal.api.repository.ProductRepository;
import com.flashdeal.api.repository.UserCouponRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class V2PessimisticLockOrderCreateStrategy implements OrderCreateStrategy {

    private final ProductRepository productRepository;
    private final UserCouponRepository userCouponRepository;
    private final OrderRepository orderRepository;

    @Override
    public String getStrategy() {
        return "v2";
    }

    @Override
    @Transactional
    public OrderResponse createOrder(OrderCreateRequest request) {
        // 락 획득 순서 고정: Product -> UserCoupon (복합 자원 교착 방지)
        Product product = productRepository.findByIdWithPessimisticLock(request.productId())
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 상품입니다. id=" + request.productId()));

        product.decreaseStock(request.quantity());

        UserCoupon userCoupon = null;
        int discountAmount = 0;

        if (request.userCouponId() != null) {
            userCoupon = userCouponRepository.findByIdWithPessimisticLock(request.userCouponId())
                    .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 사용자 쿠폰입니다. id=" + request.userCouponId()));
            userCoupon.use(request.userId());
            discountAmount = userCoupon.getCoupon().getDiscountAmount();
        }

        Order saved = orderRepository.save(
                new Order(request.userId(), product, userCoupon, request.quantity(), discountAmount)
        );
        return OrderResponse.from(saved);
    }
}