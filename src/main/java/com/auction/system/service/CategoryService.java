package com.auction.system.service;

import com.auction.system.domain.enumeration.ProductCondition;
import com.auction.system.repository.CategoryRepository;
import com.auction.system.service.dto.CategoryDTO;
import com.auction.system.service.dto.ProductConditionDTO;
import java.util.Arrays;
import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class CategoryService {

    private final CategoryRepository categoryRepository;

    public CategoryService(CategoryRepository categoryRepository) {
        this.categoryRepository = categoryRepository;
    }

    public List<CategoryDTO> findAll() {
        return categoryRepository
            .findAll(Sort.by(Sort.Direction.ASC, "id"))
            .stream()
            .map(c -> new CategoryDTO(c.getId(), c.getCategoryName()))
            .toList();
    }

    public List<ProductConditionDTO> findAllConditions() {
        return Arrays.stream(ProductCondition.values())
            .filter(ProductCondition::isSelectable)
            .map(c -> new ProductConditionDTO(c.name(), c.getLabel(), c.getDescription()))
            .toList();
    }
}
