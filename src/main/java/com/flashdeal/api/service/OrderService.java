package com.flashdeal.api.service;

import com.flashdeal.api.domain.Order;
import com.flashdeal.api.dto.OrderCreateRequest;
import com.flashdeal.api.dto.OrderResponse;
import com.flashdeal.api.repository.OrderRepository;
import com.flashdeal.api.service.strategy.OrderCreateStrategy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final Map<String, OrderCreateStrategy> strategyMap;

    public OrderService(OrderRepository orderRepository, List<OrderCreateStrategy> strategies) {
        this.orderRepository = orderRepository;
        this.strategyMap = strategies.stream()
                .collect(Collectors.toMap(OrderCreateStrategy::getStrategy, Function.identity()));
    }

    public OrderResponse createOrder(OrderCreateRequest request, String strategy) {
        OrderCreateStrategy selected = strategyMap.get(strategy);
        if (selected == null) {
            throw new IllegalArgumentException("지원하지 않는 전략입니다: " + strategy);
        }
        return selected.createOrder(request);
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrder(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 주문입니다. id=" + orderId));
        return OrderResponse.from(order);
    }
}