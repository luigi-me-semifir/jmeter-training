package com.training.demo.repository;

import com.training.demo.entity.Product;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ProductRepository extends JpaRepository<Product, Long> {

    // Requête normale avec pagination
    Page<Product> findAll(Pageable pageable);

    // ⚠️ ANTI-PATTERN 1 : Full table scan sur colonne sans index
    // LIKE avec wildcard des deux côtés = scan complet de la table 'products' (50 000 lignes)
    // Équivaut à : SELECT * FROM products WHERE description LIKE '%term%'
    @Query("SELECT p FROM Product p WHERE p.description LIKE %:term%")
    List<Product> searchByDescriptionLike(@Param("term") String term);

    // Requête correcte pour comparaison (utilise l'index sur name)
    List<Product> findByNameContainingIgnoreCase(String name);

    Page<Product> findByCategory(String category, Pageable pageable);
}
