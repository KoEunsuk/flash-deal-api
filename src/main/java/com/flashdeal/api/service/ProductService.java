package com.flashdeal.api.service;

import com.flashdeal.api.domain.Product;
import com.flashdeal.api.dto.ProductCreateRequest;
import com.flashdeal.api.dto.ProductResponse;
import com.flashdeal.api.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ProductService {

    private final ProductRepository productRepository;

    @Transactional
    public ProductResponse createProduct(ProductCreateRequest request) {
        Product saved = productRepository.save(
                new Product(request.name(), request.price(), request.stockQuantity())
        );
        return ProductResponse.from(saved);
    }
}