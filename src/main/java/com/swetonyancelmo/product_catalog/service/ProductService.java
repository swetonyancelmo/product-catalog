package com.swetonyancelmo.product_catalog.service;

import com.swetonyancelmo.product_catalog.dto.ProductRequest;
import com.swetonyancelmo.product_catalog.dto.ProductResponse;
import com.swetonyancelmo.product_catalog.entity.Product;
import com.swetonyancelmo.product_catalog.exception.ResourceNotFoundException;
import com.swetonyancelmo.product_catalog.repository.ProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.CacheConfig;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;


@Service
@CacheConfig(cacheNames = "products")
public class ProductService {

    private static final Logger log = LoggerFactory.getLogger(ProductService.class);
    private final ProductRepository productRepository;

    public ProductService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    @Transactional
    public ProductResponse create(ProductRequest request) {
        log.info("Criando novo produto no PostgreSQL: {}", request.name());
        Product product = new Product(
                request.name(),
                request.description(),
                request.price(),
                request.stockQuantity()
        );

        Product saved = productRepository.save(product);
        return ProductResponse.fromEntity(saved);
    }

    @Cacheable(key = "#id")
    @Transactional(readOnly = true)
    public ProductResponse findById(Long id) {
        long startTime = System.nanoTime();
        log.info("CACHE MISS! Buscando produto id={} diretamente no PostgreSQL...", id);

        Product product = productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Produto não encontrado com ID: " + id));

        long elapsedMs = (System.nanoTime() - startTime) / 1_000_000;
        log.info("Consulta ao PostgreSQL para id={} concluída em {} ms", id, elapsedMs);

        return ProductResponse.fromEntity(product);
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> findAll() {
        log.info("Listando todos os produtos diretamente no PostgreSQL...");
        return productRepository.findAll().stream()
                .map(ProductResponse::fromEntity)
                .collect(java.util.stream.Collectors.toList());
    }

    @CacheEvict(key = "#id")
    @Transactional
    public ProductResponse update(Long id, ProductRequest request) {
        log.info("Atualizando produto id={} no PostgreSQL e invalidando cache...", id);
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Produto não encontrado com ID: " + id));

        product.updateDetails(
                request.name(),
                request.description(),
                request.price(),
                request.stockQuantity()
        );

        Product updated = productRepository.save(product);
        return ProductResponse.fromEntity(updated);
    }

    @CacheEvict(key = "#id")
    @Transactional
    public void delete(Long id) {
        log.info("Excluindo produto id={} no PostgreSQL e invalidando cache...", id);
        if (!productRepository.existsById(id)) {
            throw new ResourceNotFoundException("Produto não encontrado com ID: " + id);
        }
        productRepository.deleteById(id);
    }

}
