# Task: Build `spring-mvc` benchmark app

Build the Spring side of a Spring MVC vs Quarkus REST benchmark. This app must be
**blocking / imperative** (Spring MVC on Tomcat, JDBC) — it is deliberately *not*
reactive. A separate Quarkus app will mirror it endpoint-for-endpoint, so every
config knob below must be matched on both sides for the comparison to be fair.

## Hard constraints (do NOT violate)

- Spring **MVC** (servlet stack, embedded **Tomcat**). NOT WebFlux, NOT Netty.
- **JDBC** via HikariCP. NOT R2DBC, NOT any reactive driver.
- Java **25**, **Gradle** build, **Spring Boot 4.0.x**.
- Two HTTP endpoints only: `/hello` and `/users/{id}`. Payloads must be identical
  to the Quarkus app (same JSON shape, same field names/order).
- A single config flag switches platform threads (Round 1) vs virtual threads
  (Round 2): `spring.threads.virtual.enabled`. Same jar, no code change.

## Prerequisites

```bash
# Java 25 + Spring Boot CLI via SDKMAN (recommended)
sdk install java 25-tem        # or any 25 build; pick one and use the SAME on Quarkus
sdk install springboot         # provides the `spring init` command
# Alternatively on macOS: brew install spring-boot
java -version                  # must report 25
spring --version
```

## Step 1 — Scaffold via Spring CLI

```bash
spring init \
  --boot-version=4.0.x \         # verify current 4.0.x with: spring init --list
  --java-version=25 \
  --build=gradle \               # Groovy DSL; use --type=gradle-project-kotlin for Kotlin DSL
  --packaging=jar \
  --group-id=com.bench \
  --artifact-id=spring-mvc \
  --name=spring-mvc \
  --package-name=com.bench.springmvc \
  --dependencies=web,jdbc,postgresql,actuator,prometheus \
  --extract spring-mvc
cd spring-mvc
```

Dependency rationale: `web` = Spring MVC + Tomcat; `jdbc` = JdbcClient + HikariCP;
`postgresql` = driver; `actuator` + `prometheus` = expose `/actuator/prometheus`
(JVM, GC, and Hikari pool metrics for the analysis) and `/actuator/health` (used as
the readiness gate before load starts).

Confirm `build.gradle` pins the Java 25 toolchain:
```groovy
java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }
```

## Step 2 — Endpoints

**`GET /hello`** — pure framework/serialization path, no DB. Return a small fixed
record serialized as JSON. Keep it tiny and byte-identical to Quarkus:
```java
public record Hello(String message) {}
// GET /hello -> 200 {"message":"hello"}
```

**`GET /users/{id}`** — single-row primary-key lookup over JDBC using `JdbcClient`
(idiomatic in Spring 6.1+/7), blocking:
```sql
SELECT id, name, email, created_at FROM users WHERE id = ?
```
Return the row as JSON (record `User(long id, String name, String email, Instant createdAt)`),
`404` if not found. No caching, no second-level cache, no projections beyond this.

## Step 3 — Database schema + seed

Provide `src/main/resources/schema.sql` and `data.sql` (or a migration) that create
an indexed table and seed enough rows that the lookup is a cheap indexed hit:
```sql
CREATE TABLE IF NOT EXISTS users (
  id          BIGINT PRIMARY KEY,
  name        TEXT NOT NULL,
  email       TEXT NOT NULL,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
-- seed ~10,000 rows (ids 1..10000)
```
The load generator will request random ids in `[1, 10000]`.

## Step 4 — Configuration (`application.properties`)

Externalize DB creds via env so the same jar runs in Docker/systemd/k8s.
**Every value marked `MATCH` must be identical on the Quarkus app.**

```properties
server.port=8080

# --- Datasource (env-driven) ---
spring.datasource.url=jdbc:postgresql://${DB_HOST:localhost}:5432/${DB_NAME:bench}
spring.datasource.username=${DB_USER:bench}
spring.datasource.password=${DB_PASS:bench}

# --- HikariCP: pin a FIXED pool (MATCH Quarkus Agroal max-size) ---
spring.datasource.hikari.maximum-pool-size=${POOL_SIZE:50}   # MATCH
spring.datasource.hikari.minimum-idle=${POOL_SIZE:50}        # = max => fixed pool
spring.datasource.hikari.connection-timeout=3000             # MATCH
spring.datasource.hikari.max-lifetime=600000                 # MATCH

# --- Thread model switch: false = Round 1, true = Round 2 ---
spring.threads.virtual.enabled=${VIRTUAL_THREADS:false}

# --- SQL init ---
spring.sql.init.mode=always

# --- Observability ---
management.endpoints.web.exposure.include=health,prometheus
management.endpoint.health.probes.enabled=true
```

Notes:
- Leave Tomcat at its default `server.tomcat.threads.max=200` for Round 1 unless you
  pin it on both sides; document whatever you choose.
- Postgres `max_connections` must comfortably exceed `POOL_SIZE * replicas` + headroom.

## Step 5 — JVM flags (pin identically on both apps)

Run both apps with the **same** runtime config so you're comparing frameworks, not GC tuning:
```
-XX:MaxRAMPercentage=75.0   # same on both; let heap scale to the container limit
# Use the default G1 GC on both (state it on camera). Same JDK 25 build on both.
```

## Step 6 — Containerize (Docker) — optional systemd note

Multi-stage Dockerfile, Java 25 base, layered jar:
```dockerfile
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY . .
RUN ./gradlew --no-daemon clean bootJar

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /src/build/libs/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75.0","-jar","/app/app.jar"]
```
If running on bare EC2 via systemd instead (to match the AP harness): build the jar,
ship it, and launch with `ExecStart=/usr/bin/java -XX:MaxRAMPercentage=75.0 -jar /opt/spring-mvc/app.jar`,
with the same env vars. Pin the app to its own node/instance, separate from the load client.

## Acceptance criteria

1. `./gradlew bootJar` builds on Java 25; jar runs and connects to Postgres.
2. `GET /hello` → `200 {"message":"hello"}`.
3. `GET /users/1` → `200` with the row; `GET /users/999999` → `404`.
4. `/actuator/health` returns `UP`; `/actuator/prometheus` exposes
   `hikaricp_connections*`, `jvm_gc_*`, and JVM memory metrics.
5. Setting `VIRTUAL_THREADS=true` flips request handling onto virtual threads with
   no code change (verify via thread name in a log/trace under load).
6. No reactive types anywhere (no `Mono`/`Flux`, no WebFlux, no R2DBC).

## Run-phase reminders (for the benchmark, not the build)

- Warm up both apps ~5 min with the same traffic before the measurement window
  (JIT tiered compilation applies to both); exclude warmup from final numbers.
- Round 1 (`VIRTUAL_THREADS=false`) and Round 2 (`true`) use the SAME jar, same DB,
  same pool, same JVM flags. Only the flag changes.
- Expectation to keep in mind: on `/users/{id}` the connection pool, not the thread
  model, is the concurrency ceiling — so VT ≈ platform threads there is the likely
  (and correct) result. `/hello` won't show a VT benefit either (nothing blocks).