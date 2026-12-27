package com.flashdeal.api.service.strategy;

import com.flashdeal.api.dto.OrderCreateRequest;
import com.flashdeal.api.dto.OrderResponse;

public interface OrderCreateStrategy {
    String getStrategy();
    OrderResponse createOrder(OrderCreateRequest request);
}