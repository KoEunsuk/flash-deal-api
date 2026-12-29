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
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class V3OptimisticLockOrderCreateWorker {

    private final ProductRepository productRepository;
    private final UserCouponRepository userCouponRepository;
    private final OrderRepository orderRepository;

    @Transactional
    public OrderResponse createOrderOnce(OrderCreateRequest request) {
        Product product = productRepository.findById(request.productId())
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 상품입니다. id=" + request.productId()));

        product.decreaseStock(request.quantity());
        // 자식 Order INSERT 전에 Product UPDATE(... WHERE version = ?) 선플러시
        productRepository.flush();

        UserCoupon userCoupon = null;
        int discountAmount = 0;

        if (request.userCouponId() != null) {
            userCoupon = userCouponRepository.findById(request.userCouponId())
                    .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 사용자 쿠폰입니다. id=" + request.userCouponId()));
            userCoupon.use(request.userId());
            userCouponRepository.flush();
            discountAmount = userCoupon.getCoupon().getDiscountAmount();
        }

        Order saved = orderRepository.save(
                new Order(request.userId(), product, userCoupon, request.quantity(), discountAmount)
        );
        return OrderResponse.from(saved);
    }
}