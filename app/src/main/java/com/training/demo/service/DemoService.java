package com.training.demo.service;

import com.training.demo.entity.Customer;
import com.training.demo.entity.Order;
import com.training.demo.entity.Product;
import com.training.demo.repository.CustomerRepository;
import com.training.demo.repository.OrderRepository;
import com.training.demo.repository.ProductRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

@Service
public class DemoService {

    private static final Logger log = LoggerFactory.getLogger(DemoService.class);

    private final ProductRepository productRepository;
    private final CustomerRepository customerRepository;
    private final OrderRepository orderRepository;
    private final MeterRegistry meterRegistry;

    // ╔══════════════════════════════════════════════════════════╗
    // ║  ANTI-PATTERN 4 : FUITE MÉMOIRE                        ║
    // ║  Liste statique jamais vidée. Chaque appel à /stats    ║
    // ║  ajoute ~100 KB. La heap monte indéfiniment.           ║
    // ╚══════════════════════════════════════════════════════════╝
    private static final List<Map<String, Object>> MEMORY_LEAK_CACHE = new CopyOnWriteArrayList<>();

    // Compteur pour les erreurs intermittentes
    private final AtomicInteger inventoryRequestCounter = new AtomicInteger(0);

    // Métriques custom
    private final Counter paymentProcessed;
    private final Counter inventoryErrors;
    private final Timer searchTimer;

    public DemoService(ProductRepository productRepository,
                       CustomerRepository customerRepository,
                       OrderRepository orderRepository,
                       MeterRegistry meterRegistry) {
        this.productRepository = productRepository;
        this.customerRepository = customerRepository;
        this.orderRepository = orderRepository;
        this.meterRegistry = meterRegistry;

        this.paymentProcessed = Counter.builder("app.payments.processed")
            .description("Nombre de paiements traités")
            .register(meterRegistry);

        this.inventoryErrors = Counter.builder("app.inventory.errors")
            .description("Erreurs lors de la récupération de l'inventaire")
            .register(meterRegistry);

        this.searchTimer = Timer.builder("app.search.duration")
            .description("Durée des recherches produit")
            .register(meterRegistry);

        // Gauge pour mesurer la fuite mémoire
        Gauge.builder("app.memory_leak.entries", MEMORY_LEAK_CACHE, List::size)
            .description("Nombre d'entrées dans le cache qui fuit (anti-pattern)")
            .register(meterRegistry);
    }

    // ─────────────────────────────────────────────────────────────
    // ENDPOINT NORMAL : liste paginée des produits
    // ─────────────────────────────────────────────────────────────
    public Page<Product> getProducts(int page, int size) {
        log.info("Fetching products page={} size={}", page, size);
        Pageable pageable = PageRequest.of(page, size);
        return productRepository.findAll(pageable);
    }

    // ─────────────────────────────────────────────────────────────
    // ╔══════════════════════════════════════════════════════════╗
    // ║  ANTI-PATTERN 1 : REQUÊTE SQL SANS INDEX               ║
    // ║  SELECT * FROM products WHERE description LIKE '%term%' ║
    // ║  → Full Table Scan sur 50 000 lignes                   ║
    // ║  → Visible dans Tempo (span JDBC > 5s sous charge)     ║
    // ╚══════════════════════════════════════════════════════════╝
    public List<Product> searchProducts(String term) {
        log.warn("[ANTI-PATTERN] Full table scan on 'description' (no index) for term='{}'", term);
        return searchTimer.record(() -> {
            long start = System.currentTimeMillis();
            List<Product> results = productRepository.searchByDescriptionLike(term);
            long elapsed = System.currentTimeMillis() - start;
            log.info("Search completed in {}ms, found {} results", elapsed, results.size());
            return results;
        });
    }

    // ─────────────────────────────────────────────────────────────
    // ╔══════════════════════════════════════════════════════════╗
    // ║  ANTI-PATTERN 2 : REQUÊTES N+1                         ║
    // ║  1 requête pour charger les orders                     ║
    // ║  + N requêtes pour charger chaque Product              ║
    // ║  + N requêtes pour charger chaque Customer             ║
    // ║  = 1 + 2N requêtes SQL au total                        ║
    // ║  Visible dans Tempo : avalanche de spans JDBC          ║
    // ╚══════════════════════════════════════════════════════════╝
    public List<Map<String, Object>> getOrderSummaries() {
        log.warn("[ANTI-PATTERN] N+1 queries: loading all orders then fetching each product/customer individually");

        // Requête 1 : charger toutes les commandes (sans pagination = anti-pattern bonus)
        List<Order> orders = orderRepository.findAll();
        log.info("Loaded {} orders, now triggering {} additional queries...", orders.size(), orders.size() * 2);

        // Requêtes 2..N+1 : un SELECT par order pour le produit + un SELECT par order pour le customer
        return orders.stream().map(order -> {
            // ⚠️ N requêtes supplémentaires
            Product product = productRepository.findById(order.getProductId()).orElse(null);
            // ⚠️ N requêtes supplémentaires
            Customer customer = customerRepository.findById(order.getCustomerId()).orElse(null);

            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("orderId", order.getId());
            summary.put("status", order.getStatus());
            summary.put("totalPrice", order.getTotalPrice());
            summary.put("createdAt", order.getCreatedAt());
            summary.put("productName", product != null ? product.getName() : "N/A");
            summary.put("productPrice", product != null ? product.getPrice() : 0);
            summary.put("customerName", customer != null ? customer.getFullName() : "N/A");
            summary.put("customerEmail", customer != null ? customer.getEmail() : "N/A");
            return summary;
        }).collect(Collectors.toList());
    }

    // ─────────────────────────────────────────────────────────────
    // ╔══════════════════════════════════════════════════════════╗
    // ║  ANTI-PATTERN 3 : APPEL SYNCHRONE BLOQUANT            ║
    // ║  Thread.sleep() à l'intérieur d'une @Transactional     ║
    // ║  → Le thread est bloqué 2-5 secondes                   ║
    // ║  → La connexion DB est occupée pendant ce temps        ║
    // ║  → Avec pool=3 + 50 threads JMeter = saturation totale ║
    // ║  Visible : hikaricp.connections.pending > 0            ║
    // ╚══════════════════════════════════════════════════════════╝
    @Transactional
    public Map<String, Object> processPayment(Map<String, Object> paymentRequest) {
        String orderId = String.valueOf(paymentRequest.get("orderId"));
        BigDecimal amount = new BigDecimal(String.valueOf(paymentRequest.getOrDefault("amount", "0")));

        log.info("[ANTI-PATTERN] Processing payment for orderId={}, amount={} - calling external gateway...", orderId, amount);

        // Simule un appel HTTP synchrone à une passerelle de paiement externe
        // La connexion DB est maintenue ouverte pendant tout ce temps ← le vrai problème
        try {
            int delayMs = ThreadLocalRandom.current().nextInt(2000, 5001);
            log.debug("Simulating external payment gateway call (delay={}ms)...", delayMs);
            Thread.sleep(delayMs); // ⚠️ Anti-pattern : blocage synchrone
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Payment processing interrupted", e);
        }

        // Après le délai, on fait quand même une opération DB (la connexion était retenue)
        long productCount = productRepository.count(); // opération DB triviale pour consommer la connexion

        paymentProcessed.increment();
        log.info("Payment processed successfully for orderId={}", orderId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "SUCCESS");
        result.put("transactionId", UUID.randomUUID().toString());
        result.put("orderId", orderId);
        result.put("amount", amount);
        result.put("processedAt", LocalDateTime.now().toString());
        result.put("_debug_productCount", productCount);
        return result;
    }

    // ─────────────────────────────────────────────────────────────
    // ╔══════════════════════════════════════════════════════════╗
    // ║  ANTI-PATTERN 4 : FUITE MÉMOIRE                        ║
    // ║  MEMORY_LEAK_CACHE grandit à chaque appel              ║
    // ║  Chaque entrée contient ~100 KB de données             ║
    // ║  Visible : jvm.memory.used monte sans jamais redescendre║
    // ╚══════════════════════════════════════════════════════════╝
    public Map<String, Object> generateStats() {
        // ⚠️ Accumulation infinie de données en mémoire
        Map<String, Object> entry = new HashMap<>();
        entry.put("timestamp", System.currentTimeMillis());
        entry.put("requestId", UUID.randomUUID().toString());
        // ⚠️ 100 KB de données par requête, jamais libérés
        entry.put("payload", new byte[100 * 1024]);
        entry.put("metadata", Map.of(
            "productsCount", productRepository.count(),
            "ordersCount", orderRepository.count()
        ));

        MEMORY_LEAK_CACHE.add(entry); // ⚠️ Jamais vidé

        log.warn("[ANTI-PATTERN] Memory leak: MEMORY_LEAK_CACHE now has {} entries (~{}MB)",
            MEMORY_LEAK_CACHE.size(),
            (MEMORY_LEAK_CACHE.size() * 100) / 1024);

        Runtime rt = Runtime.getRuntime();
        long usedMemoryMB = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);

        return Map.of(
            "cacheEntries", MEMORY_LEAK_CACHE.size(),
            "estimatedLeakMB", (MEMORY_LEAK_CACHE.size() * 100) / 1024,
            "jvmUsedMemoryMB", usedMemoryMB,
            "jvmMaxMemoryMB", rt.maxMemory() / (1024 * 1024)
        );
    }

    // ─────────────────────────────────────────────────────────────
    // ╔══════════════════════════════════════════════════════════╗
    // ║  ANTI-PATTERN 5 : ERREURS INTERMITTENTES               ║
    // ║  1 requête sur 3 retourne une erreur 500               ║
    // ║  Simule un service instable / flapping                 ║
    // ║  Visible : http.server.requests avec status=500        ║
    // ╚══════════════════════════════════════════════════════════╝
    public List<Map<String, Object>> getInventory() {
        int count = inventoryRequestCounter.incrementAndGet();

        // ⚠️ Échec déterministe : 1 requête sur 3
        if (count % 3 == 0) {
            inventoryErrors.increment();
            log.error("[ANTI-PATTERN] Inventory service unavailable (request #{}) - intermittent error", count);
            throw new RuntimeException("Inventory service temporarily unavailable (circuit open)");
        }

        log.info("Fetching inventory data (request #{})", count);

        // Retourne des données simulées pour les requêtes qui réussissent
        List<Map<String, Object>> inventory = new ArrayList<>();
        List<String> categories = List.of("Electronics", "Clothing", "Food", "Sports", "Books");

        for (String category : categories) {
            Page<Product> page = productRepository.findByCategory(category, PageRequest.of(0, 10));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("category", category);
            item.put("totalItems", page.getTotalElements());
            item.put("sampleProducts", page.getContent().stream()
                .map(p -> Map.of("id", p.getId(), "name", p.getName(), "stock", p.getStockQuantity()))
                .collect(Collectors.toList()));
            inventory.add(item);
        }

        return inventory;
    }

    // ─────────────────────────────────────────────────────────────
    // Méthode utilitaire : infos de santé de l'app
    // ─────────────────────────────────────────────────────────────
    public Map<String, Object> getAppInfo() {
        Runtime rt = Runtime.getRuntime();
        return Map.of(
            "productsCount", productRepository.count(),
            "customersCount", customerRepository.count(),
            "ordersCount", orderRepository.count(),
            "memoryLeakEntries", MEMORY_LEAK_CACHE.size(),
            "jvmUsedMemoryMB", (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024),
            "activeAntiPatterns", List.of(
                "1-SQL_NO_INDEX: /api/products/search",
                "2-N_PLUS_ONE: /api/orders",
                "3-BLOCKING_CALL: /api/payment (POST)",
                "4-MEMORY_LEAK: /api/stats",
                "5-INTERMITTENT_ERRORS: /api/inventory"
            )
        );
    }
}
