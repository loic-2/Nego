# Le Petit du Marché — Backend

Backend Spring Boot pour le bot de négociation WhatsApp "Le Petit du Marché".

## Stack
- **Java 21** + **Spring Boot 3.3.12**
- **PostgreSQL 15** (schéma géré par Liquibase)
- **HikariCP** (pool 20 connexions max)
- **Testcontainers** (tests d'intégration)

## Architecture

### Hybrid Handoff — Mute State (FR-8, Story 2.1)

Le mécanisme de **Hybrid Handoff** empêche le bot d'envoyer des messages à un client
avec lequel le vendeur est en train d'interagir manuellement.

**Flux :**
```
1. Vendeur envoie un message manuel au client (WhatsApp fromMe=true)
2. n8n reçoit le webhook → POST /api/v1/mute/set (vendorId, clientId)
3. Redis: SET mute:{vendorId}:{clientId} "MUTED" (TTL 30min)
4. PostgreSQL: INSERT/UPDATE bot_mute_state (muted=true)
5. Quand le bot a fini son délai variable (45-120s) → GET /api/v1/mute/check/{clientId}
6. Si muted=true → le bot DROP le message (ne l'envoie pas)
7. Si muted=false → envoi normal via WhatsApp
```

**Démutage (FR-10) :**
```
Vendeur → "continue +237XXXXXXXXX" (commande secrète)
→ POST /api/v1/mute/clear → Redis DEL + DB muted=false
→ Le bot peut à nouveau envoyer des messages à ce client
```

**Endpoints (protégés par OTP) :**
- `POST /api/v1/mute/set` — Mettre en mute
- `GET /api/v1/mute/check/{clientId}` — Vérifier l'état
- `POST /api/v1/mute/clear` — Démuter

**Chaos Hardening :**
- Redis KO → fallback PostgreSQL direct
- Redis + DB KO → fail-open (le bot envoie, mieux vaut un message en trop qu'un client ignoré)
- TTL Redis 30min → auto-expiry si le vendeur oublie de démuter
- Double set mute → idempotent

## Démarrage Local

### Prérequis
- Java 21
- Docker + Docker Compose
- Maven (ou utiliser `./mvnw`)

### Lancer PostgreSQL + Application

```bash
# 1. Démarrer PostgreSQL (+ Spring Boot si image Docker dispo)
docker-compose up -d

# 2. Compiler (sans tests)
./mvnw clean package -DskipTests

# 3. Lancer l'application
java -jar target/backend-0.0.1-SNAPSHOT.jar

# 4. Vérifier la santé
curl http://localhost:8080/actuator/health
```

### Variables d'environnement (override)

| Variable | Défaut | Description |
|----------|--------|-------------|
| `DB_HOST` | `localhost` | Hôte PostgreSQL |
| `DB_PORT` | `5432` | Port PostgreSQL |
| `DB_NAME` | `lepetit` | Nom de la base |
| `DB_USER` | `lepetit` | Utilisateur |
| `DB_PASSWORD` | `lepetit` | Mot de passe |

### Exécuter les Tests

```bash
# ⚠️ Convention : la DB PostgreSQL doit être démarrée avant les tests d'intégration
# C'est la bonne pratique : Docker est géré hors du code Java (pas de Testcontainers)
docker compose up -d db

# Tous les tests (unit + intégration Liquibase)
./mvnw test

# Tests unitaires uniquement (sans DB)
./mvnw test -Dtest="LogSanitizationTest"

# Nettoyage
docker compose down
```

> **Pourquoi pas Testcontainers ?**
> Docker doit rester hors du code Java. Les containers sont gérés par `docker compose`,
> pas par des dépendances Maven. C'est la séparation correcte infrastructure/code.

## Structure

```
src/main/java/com/lepetitdumarche/
├── LePetitDuMarcheApplication.java
├── api/controller/      # REST controllers (stubs → implémentés dans Story 2.x, 4.x)
├── api/dto/             # DTOs de requête/réponse
├── config/              # MdcRequestFilter (requestId logging)
├── domain/              # 12 entités JPA
├── exception/           # Handlers d'exception
├── repository/          # Interfaces JpaRepository
└── service/             # PricingService, LLMOrchestrationService (stubs → Story 1.2, 2.2)

src/main/resources/
├── application.yml      # Configuration principale
├── application-test.yml # Profil test (Testcontainers)
├── logback-spring.xml   # Logs JSON structurés (NFR-14 compliant)
└── db/changelog/        # Migrations Liquibase (001 → 009)
```

## Schéma Base de Données

12 tables gérées par Liquibase :

| Table | Story | Usage |
|-------|-------|-------|
| `vendors` | 1.1 | Données vendeur |
| `vendor_phone_numbers` | 1.1 | Routing n8n |
| `client_profiles` | 1.1 | Profils acheteurs |
| `vendor_catalogue` | 1.1 | Source de vérité prix (ARCH-1) |
| `vendor_personas` | 1.1 | Configuration ton LLM |
| `conversations` | 1.1 | Historique messages (FR-9) |
| `negotiations` | 1.1 | Décisions de prix |
| `orders` | 1.1 | Commandes CaD |
| `audit_log` | 1.1 | Trail d'audit (NFR-14) |
| `oversell_config` | 1.1* | Fondation Epic 3 (ARCH-14) |
| `no_respond_list` | 1.1* | Fondation Epic 3 (ARCH-14) |
| `vendor_admin_sessions` | 1.1* | Fondation Epic 3 (ARCH-14) |

\* Créées dans Epic 1 comme fondations architecturales — utilisées dans Epic 3.
\* Décision documentée dans `_bmad-output/planning-artifacts/implementation-readiness-report-2026-05-11.md#M2`.

### Pattern Expand-Contract Liquibase (ARCH-12, H10)

Toutes les migrations de schéma suivent le **pattern expand-contract** :
- **JAMAIS** modifier un changeset déjà appliqué — toujours créer un NOUVEAU changeset (011+)
- **JAMAIS** `dropColumn`, `modifyDataType`, `renameColumn`, `dropTable`, `dropIndex`
- Uniquement : `addColumn`, `createTable`, `createIndex`
- Toute évolution des tables fondations Epic 3 (`oversell_config`, `no_respond_list`, `vendor_admin_sessions`) se fait par nouveau changeset Liquibase

**Migrations par story :**

| Changeset | Story | Contenu |
|-----------|-------|---------|
| 001-007 | 1.1 | Schéma initial (9 tables) |
| 008 | 1.1 | Fondations Epic 3 (`oversell_config`, `no_respond_list`, `vendor_admin_sessions`) |
| 009 | 1.1 | Index de performance |
| 010 | 1.4 | Chiffrement pgcrypto (NFR-13) |
| 011 | 1.5 | Expand-Contract Epic 3 : `session_timeout_minutes`, `reason`, index `idx_oc_vendor_id`, `idx_vas_updated_at` |

**Tests de validation :**
- `LiquibaseMigrationTest` — 12 tables, tous les index, colonnes, contraintes
- `LiquibaseExpandContractTest` — données préservées, changesets stables, types prix INTEGER
- `LiquibaseEpic3SchemaTest` — colonnes/index spécifiques Epic 3, idempotence, données seed préservées

## Sécurité (NFR-14)

Les valeurs de prix (`base_price`, `suggested_price`, `agreed_price`) ne sont **jamais** exposées dans les logs.
Validé par `LogSanitizationTest` (4 tests).
