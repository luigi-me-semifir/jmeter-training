package com.training.demo.controller;

import com.training.demo.entity.Product;
import com.training.demo.service.DemoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class ApiController {

    private static final Logger log = LoggerFactory.getLogger(ApiController.class);
    private final DemoService demoService;

    public ApiController(DemoService demoService) {
        this.demoService = demoService;
    }

    // ─── ENDPOINT SAIN ───────────────────────────────────────────
    // Référence de performance : pagination correcte, requête indexée
    @GetMapping("/products")
    public ResponseEntity<Page<Product>> getProducts(
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "20") int size) {
        log.debug("GET /api/products page={} size={}", page, size);
        return ResponseEntity.ok(demoService.getProducts(page, size));
    }

    // ─── ANTI-PATTERN 1 : SQL SANS INDEX ─────────────────────────
    // Symptômes attendus dans JMeter :
    //   • Response Time élevé (2-10s sous charge)
    //   • Throughput faible
    //   • Dans Tempo : span JDBC avec SQL LIKE sans index
    @GetMapping("/products/search")
    public ResponseEntity<List<Product>> searchProducts(@RequestParam String term) {
        log.info("GET /api/products/search?term={} [ANTI-PATTERN: no-index query]", term);
        return ResponseEntity.ok(demoService.searchProducts(term));
    }

    // ─── ANTI-PATTERN 2 : N+1 QUERIES ────────────────────────────
    // Symptômes attendus dans JMeter :
    //   • Response Time très élevé (N*2 + 1 requêtes SQL)
    //   • Saturation du pool de connexions
    //   • Dans Tempo : des centaines de spans JDBC par requête
    @GetMapping("/orders")
    public ResponseEntity<List<Map<String, Object>>> getOrders() {
        log.info("GET /api/orders [ANTI-PATTERN: N+1 queries, no pagination]");
        return ResponseEntity.ok(demoService.getOrderSummaries());
    }

    // ─── ANTI-PATTERN 3 : APPEL BLOQUANT ─────────────────────────
    // Symptômes attendus dans JMeter :
    //   • Response Time: 2000-5000ms systématiquement
    //   • Avec 50 threads : timeout pool DB (hikari.pending > 0)
    //   • Dans Grafana : hikaricp_connections_pending monte
    @PostMapping("/payment")
    public ResponseEntity<Map<String, Object>> processPayment(@RequestBody Map<String, Object> payment) {
        log.info("POST /api/payment [ANTI-PATTERN: blocking synchronous call in @Transactional]");
        return ResponseEntity.ok(demoService.processPayment(payment));
    }

    // ─── ANTI-PATTERN 4 : FUITE MÉMOIRE ──────────────────────────
    // Symptômes attendus dans JMeter :
    //   • Après 100+ appels : JVM heap monte continuellement
    //   • Possible OutOfMemoryError après des milliers d'appels
    //   • Dans Grafana : jvm_memory_used_bytes monte sans jamais baisser
    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> getStats() {
        log.info("GET /api/stats [ANTI-PATTERN: memory leak]");
        return ResponseEntity.ok(demoService.generateStats());
    }

    // ─── ANTI-PATTERN 5 : ERREURS INTERMITTENTES ─────────────────
    // Symptômes attendus dans JMeter :
    //   • ~33% de requêtes en erreur (HTTP 500)
    //   • Error % dans Summary Report : ~33%
    //   • Dans Grafana : http_server_requests_seconds_count{status="500"}
    @GetMapping("/inventory")
    public ResponseEntity<List<Map<String, Object>>> getInventory() {
        log.info("GET /api/inventory [ANTI-PATTERN: intermittent errors - 1/3 fail]");
        return ResponseEntity.ok(demoService.getInventory());
    }

    // ─── INFO ─────────────────────────────────────────────────────
    @GetMapping("/info")
    public ResponseEntity<Map<String, Object>> getInfo() {
        return ResponseEntity.ok(demoService.getAppInfo());
    }

    // Handler global pour les erreurs métier
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<Map<String, Object>> handleServiceError(RuntimeException ex) {
        log.error("Service error: {}", ex.getMessage());
        return ResponseEntity.internalServerError()
            .body(Map.of(
                "error", ex.getMessage(),
                "timestamp", System.currentTimeMillis(),
                "type", ex.getClass().getSimpleName()
            ));
    }
}
