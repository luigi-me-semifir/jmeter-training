# 🎯 Formation JMeter Avancé — Application Anti-Patterns

Application monolithique Spring Boot avec **5 anti-patterns volontaires** à détecter via l'analyse combinée des métriques (Prometheus/Grafana), des logs (Loki) et des traces (OpenTelemetry/Tempo).

---

## 📐 Architecture

```
┌─────────────────────────────────────────────────────────────┐
│                         FORMATION                           │
│                                                             │
│  JMeter ──────────────► App Spring Boot :8080              │
│                              │                              │
│              ┌───────────────┼───────────────┐             │
│              ▼               ▼               ▼             │
│         SQL Server      OTel Agent      Loki Appender      │
│           :1433          (traces)          (logs)           │
│                              │               │             │
│                         OTel Collector   Loki :3100        │
│                              │                             │
│                         Tempo :3200                        │
│                                                             │
│  Prometheus :9090 ◄── scrape /actuator/prometheus          │
│       │                                                     │
│  Grafana :3000 ◄──── Prometheus + Loki + Tempo            │
└─────────────────────────────────────────────────────────────┘
```

---

## 🚀 Démarrage rapide

### Prérequis

- Docker Desktop ≥ 24 avec au moins **6 GB de RAM** alloués
- JMeter 5.6+ (pour exécuter le plan de test)
- ~10 GB d'espace disque libre

### Lancement

```bash
# Cloner le repo puis :
cd jmeter-training

# Démarrer tous les services (première fois : ~5min pour build + init DB)
docker compose up --build

# Attendre que l'app soit disponible :
curl http://localhost:8080/actuator/health
# → {"status":"UP",...}

# Vérifier les données chargées :
curl http://localhost:8080/api/info
```

### URLs d'accès

| Service      | URL                          | Credentials  |
|-------------|------------------------------|--------------|
| Application | http://localhost:8080        | —            |
| Grafana     | http://localhost:3000        | admin / admin |
| Prometheus  | http://localhost:9090        | —            |
| Loki        | http://localhost:3100        | —            |
| Tempo       | http://localhost:3200        | —            |

---

## 🔍 Les 5 Anti-Patterns

### AP1 — Requête SQL sans index
- **Endpoint** : `GET /api/products/search?term=electronics`
- **Problème** : `SELECT * FROM products WHERE description LIKE '%term%'`  
  La colonne `description` n'est pas indexée → **Full Table Scan** sur 50 000 lignes
- **JMeter** : Thread Group `[AP1]`, 20 threads
- **Grafana** : Panel "Latence p95/p99" — pic sur `/api/products/search`
- **Tempo** : Span JDBC avec duration >> 1s

### AP2 — Requêtes N+1
- **Endpoint** : `GET /api/orders`
- **Problème** : 1 requête pour charger les orders + N requêtes Product + N requêtes Customer  
  → **1 + 2×N requêtes SQL** (N peut être > 1000)
- **JMeter** : Thread Group `[AP2]`, 5 threads suffisent pour saturer
- **Grafana** : Pool de connexions saturé
- **Tempo** : Une trace contient des centaines de spans JDBC

### AP3 — Appel synchrone bloquant
- **Endpoint** : `POST /api/payment`
- **Problème** : `Thread.sleep(2000-5000ms)` à l'intérieur d'une `@Transactional`  
  → Thread bloqué + connexion DB maintenue pendant 2-5s
- **JMeter** : Thread Group `[AP3]`, 50 threads → saturation pool (max=3)
- **Grafana** : `hikaricp_connections_pending` > 0, threads BLOCKED
- **Tempo** : Span avec gap visible (le sleep)

### AP4 — Fuite mémoire
- **Endpoint** : `GET /api/stats`
- **Problème** : `MEMORY_LEAK_CACHE` (liste statique) accumule ~100 KB par requête, jamais vidé
- **JMeter** : Thread Group `[AP4]`, 10 threads pendant 5 minutes
- **Grafana** : `jvm_memory_used_bytes` (heap) monte sans jamais redescendre
- **Gauge** : `app_memory_leak_entries` croît linéairement

### AP5 — Erreurs intermittentes
- **Endpoint** : `GET /api/inventory`
- **Problème** : 1 requête sur 3 lève une `RuntimeException` → HTTP 500
- **JMeter** : Thread Group `[AP5]`, voir Error % ≈ 33% dans Summary Report
- **Grafana** : Panel "Taux d'erreur par endpoint"
- **Loki** : Requête `{app="antipatterns-demo"} |= "ANTI-PATTERN" |= "intermittent"`

---

## 📋 Plan de test JMeter

### Ouvrir le plan
```bash
jmeter -t jmeter/test-plan.jmx
```

### Structure du plan
```
Test Plan
├── HTTP Request Defaults (HOST=localhost, PORT=8080)
├── HTTP Headers (Accept: application/json)
├── setUp — Health Check (stoppe si l'app n'est pas dispo)
├── [00] BASELINE — 10 threads, endpoint /api/products (référence)
├── [AP1] SQL SANS INDEX — 20 threads, /api/products/search
├── [AP2] N+1 QUERIES — 5 threads, /api/orders
├── [AP3] APPEL BLOQUANT — 50 threads, POST /api/payment
├── [AP4] FUITE MÉMOIRE — 10 threads, /api/stats
├── [AP5] ERREURS INTERMITTENTES — 30 threads, /api/inventory
├── Summary Report → results/summary.jtl
└── Aggregate Report → results/aggregate.jtl
```

### Lancement en ligne de commande
```bash
mkdir -p jmeter/results
jmeter -n -t jmeter/test-plan.jmx \
       -l jmeter/results/run-$(date +%Y%m%d-%H%M%S).jtl \
       -e -o jmeter/results/html-report \
       -Jjmeter.reportgenerator.overall_granularity=5000
```

---

## 📊 Exercices de détection

### Exercice 1 — Identifier les endpoints lents
1. Lancer JMeter (tous les Thread Groups actifs)
2. Ouvrir Grafana → Dashboard "Anti-Patterns"
3. Observer le panel "Latence p95/p99 par endpoint"
4. **Question** : Quel endpoint dépasse systématiquement 2s ?

### Exercice 2 — Corréler logs et traces
1. Dans Grafana → Explore → Loki
2. Requête : `{app="antipatterns-demo"} |= "ANTI-PATTERN"`
3. Cliquer sur un log avec `traceId=xxx`
4. Cliquer "🔍 Ouvrir dans Tempo"
5. **Question** : Combien de spans JDBC pour une seule requête `/api/orders` ?

### Exercice 3 — Fuite mémoire
1. Attendre 2-3 minutes avec le Thread Group `[AP4]` actif
2. Grafana → Panel "JVM Heap Memory"
3. **Question** : La heap redescend-elle après les GC ? Pourquoi ?

### Exercice 4 — Saturation du pool
1. Avec `[AP3]` (50 threads de paiement)
2. Grafana → Panel "HikariCP"
3. **Question** : Que se passe-t-il quand `hikaricp_connections_active = 3` ?  
   Combien de threads sont en file d'attente ?

### Exercice 5 — Error budget
1. Exécuter `[AP5]` pendant 5 minutes
2. JMeter → Summary Report
3. **Question** : Quel est le taux d'erreur exact ? Correspond-il au 33% théorique ?  
   Pourquoi peut-il y avoir des écarts ?

---

## 🔧 Commandes utiles

```bash
# Voir les logs de l'app en temps réel
docker compose logs -f app

# Voir les logs HikariCP (connexions)
docker compose logs -f app | grep -i hikari

# Redémarrer uniquement l'app (sans reconstruire)
docker compose restart app

# Réinitialiser la base de données
docker compose rm -f init-db
docker compose up init-db

# Voir les métriques Prometheus brutes
curl http://localhost:8080/actuator/prometheus | grep hikaricp

# Voir la taille du cache qui fuit
curl http://localhost:8080/api/stats | python3 -m json.tool

# Arrêter tout proprement
docker compose down

# Tout supprimer (volumes inclus = reset BDD)
docker compose down -v
```

---

## 🏋️ Corrections possibles (à implémenter après détection)

| Anti-Pattern | Correction |
|---|---|
| AP1 — SQL sans index | `CREATE INDEX idx_product_description ON products(description);` |
| AP2 — N+1 | Utiliser `@Query` avec `JOIN FETCH` ou `@EntityGraph` |
| AP3 — Appel bloquant | Utiliser `@Async` + `CompletableFuture`, ou WebClient réactif |
| AP4 — Fuite mémoire | Utiliser un cache borné (`Caffeine`) avec TTL |
| AP5 — Erreurs intermittentes | Implémenter Circuit Breaker (Resilience4j) |
| Pool sous-dimensionné | Augmenter `maximum-pool-size` à 10-20 |

---

## 📁 Structure du projet

```
jmeter-training/
├── docker-compose.yml          # Orchestration de tous les services
├── README.md                   # Ce fichier
├── app/                        # Application Spring Boot
│   ├── Dockerfile              # Multi-stage build + OTel agent
│   ├── pom.xml
│   └── src/main/java/com/training/demo/
│       ├── entity/             # Product, Customer, Order
│       ├── repository/         # Spring Data JPA (avec no-index query)
│       ├── service/            # DemoService (5 anti-patterns)
│       └── controller/         # ApiController (5 endpoints)
├── sql/
│   ├── init.sql                # 50K produits, 5K clients, 200K commandes
│   └── init-entrypoint.sh     # Script d'attente + init
├── observability/
│   ├── otel/                   # OTel Collector config
│   ├── prometheus/             # prometheus.yml
│   ├── loki/                   # loki-config.yml
│   ├── tempo/                  # tempo.yml
│   └── grafana/                # Datasources + Dashboard pré-configuré
└── jmeter/
    └── test-plan.jmx           # Plan de test complet (5 scénarios)
```
