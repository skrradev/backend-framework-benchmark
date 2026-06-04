# Task: Build `spring-mvc-virtual-threads` benchmark app

A standalone, fixed-purpose project in the benchmark monorepo. This is the Spring app
whose request handling runs on **virtual threads**, over Spring MVC (Tomcat) and
**blocking JDBC** via HikariCP. It is one of four sibling apps (the others: `spring-mvc`,
`quarkus-rest`, `quarkus-rest-virtual-threads`); they must stay identical except for
framework and thread model. Never toggle thread models at runtime — this project is
virtual-threads-only.

Monorepo context: lives in `benchmark/spring-mvc-virtual-threads/`. Dependency versions
come from the root `gradle/libs.versions.toml` (single source of truth for Java 25,
Spring Boot, driver, Micrometer). Records/SQL (and ideally the controllers) come from the
shared `common` module. Schema/seed come from `benchmark/db/`.

## Hard constraints (do NOT violate)

- Spring **MVC** (servlet stack, embedded **Tomcat**). NOT WebFlux, NOT Netty.
- **JDBC** via HikariCP. NOT R2DBC, NOT any reactive driver.
- **Virtual threads enabled** via `spring.threads.virtual.enabled=true` (the only
  difference from the `spring-mvc` blocking app).
- Java **25**, **Gradle**, **Spring Boot 4.0.x**.
- Two endpoints only: `/hello` and `/users/{id}`. Payloads byte-identical across all four
  apps (same JSON shape, field names, order).

Notes vs the other apps: Spring MVC sits on Tomcat; Quarkus REST on Vert.x/Netty. Ops
paths differ from Quarkus — health `/actuator/health`, metrics `/actuator/prometheus`.
The only intended difference from `spring-mvc` is the one virtual-threads property;
everything else must match.

## Step 1 — Scaffold via Spring CLI

```bash
spring init \
  --boot-version=4.0.x \         # verify current 4.0.x with: spring init --list
  --java-version=25 \
  --build=gradle \               # Groovy DSL; use --type=gradle-project-kotlin for Kotlin DSL
  --packaging=jar \
  --group-id=com.bench \
  --artifact-id=spring-mvc-virtual-threads \
  --name=spring-mvc-virtual-threads \
  --package-name=com.bench.springmvcvt \
  --dependencies=web,jdbc,postgresql,actuator,prometheus \
  --extract spring-mvc-virtual-threads
cd spring-mvc-virtual-threads
```

`web` = Spring MVC + Tomcat; `jdbc` = JdbcClient + HikariCP; `postgresql` = driver;
`actuator` + `prometheus` = `/actuator/prometheus` (JVM, GC, Hikari pool metrics) and
`/actuator/health` (readiness gate before load starts).

Pin the Java 25 toolchain in `build.gradle`:
```groovy
java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }
```

## Step 2 — Endpoints

The handler code is identical to the blocking app; virtual threads are enabled by config,
not code.

```java
public record Hello(String message) {}

@RestController
public class HelloController {
    @GetMapping("/hello")
    public Hello hello() { return new Hello("hello"); }   // -> {"message":"hello"}
}
```

```java
public record User(long id, String name, String email, Instant createdAt) {}

@RestController
public class UserController {
    private final JdbcClient jdbc;
    UserController(JdbcClient jdbc) { this.jdbc = jdbc; }

    @GetMapping("/users/{id}")
    public ResponseEntity<User> get(@PathVariable long id) {
        return jdbc.sql("SELECT id, name, email, created_at FROM users WHERE id = ?")
            .param(id)
            .query((rs, n) -> new User(rs.getLong("id"), rs.getString("name"),
                    rs.getString("email"), rs.getTimestamp("created_at").toInstant()))
            .optional()
            .map(ResponseEntity::ok)
            .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
```
Same query and shape as the other apps. No caching, no projections.

## Step 3 — Database (shared schema)

Apply `benchmark/db/schema.sql` + `data.sql` to this app's Postgres:
```sql
CREATE TABLE IF NOT EXISTS users (
  id BIGINT PRIMARY KEY, name TEXT NOT NULL, email TEXT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
-- seed ~10,000 rows (ids 1..10000); loadgen requests random ids in [1,10000]
```

## Step 4 — Configuration (`application.properties`)

Every `MATCH` value must be identical across all four apps.

```properties
server.port=8080

# --- Virtual threads: the one difference from spring-mvc ---
spring.threads.virtual.enabled=true

spring.datasource.url=jdbc:postgresql://${DB_HOST:localhost}:5432/${DB_NAME:bench}
spring.datasource.username=${DB_USER:bench}
spring.datasource.password=${DB_PASS:bench}

# HikariCP: fixed pool (MATCH Quarkus Agroal max-size)
spring.datasource.hikari.maximum-pool-size=${POOL_SIZE:50}   # MATCH
spring.datasource.hikari.minimum-idle=${POOL_SIZE:50}        # = max => fixed
spring.datasource.hikari.connection-timeout=3000             # MATCH
spring.datasource.hikari.max-lifetime=600000                 # MATCH

spring.sql.init.mode=always

management.endpoints.web.exposure.include=health,prometheus
management.endpoint.health.probes.enabled=true
```

With virtual threads enabled, Tomcat handles each request on a virtual thread, so
`server.tomcat.threads.max` no longer bounds concurrency the way it does for the blocking
app — leave it at default. Postgres `max_connections` must exceed
`POOL_SIZE * replicas` + headroom.

## Step 5 — JVM flags (identical across all four apps)

```
-XX:MaxRAMPercentage=75.0   # default G1 GC; same JDK 25 build everywhere
```

## Step 6 — Virtual-thread pinning check (Java 25)

JEP 491 (shipped in JDK 24, included in 25) removed `synchronized` pinning, so the
Postgres JDBC driver will not pin the carrier. No special framework is needed, but
confirm there is no unexpected pinning under load — e.g. record JFR and check for
`jdk.VirtualThreadPinned` events. If pinning appears, the VT numbers are not trustworthy
until resolved.

## Step 7 — Containerize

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
systemd alternative:
`ExecStart=/usr/bin/java -XX:MaxRAMPercentage=75.0 -jar /opt/spring-mvc-virtual-threads/app.jar`,
same env, on its own instance separate from the load client.

## Acceptance criteria

1. `./gradlew bootJar` builds on Java 25; jar runs and connects to Postgres.
2. `GET /hello` -> `200 {"message":"hello"}` (identical bytes to the other apps).
3. `GET /users/1` -> `200` with the row; `GET /users/999999` -> `404`.
4. `/actuator/health` is `UP`; `/actuator/prometheus` exposes `hikaricp_connections*`,
   `jvm_gc_*`, JVM memory metrics.
5. Under load, request handling runs on **virtual threads** (verify by thread name) with
   no unexpected pinning.
6. No reactive types (no WebFlux, no R2DBC, no `Mono`/`Flux`).
7. Differs from `spring-mvc` only by `spring.threads.virtual.enabled=true` — no other
   source or config differences.

## Run-phase reminders

- Warm up ~5 min with the same traffic before measuring (JIT applies); exclude warmup.
- Expectation: `/hello` does no blocking I/O, so virtual threads give no benefit there.
  On `/users/{id}` the fixed Hikari pool is the concurrency ceiling, so virtual threads
  will likely match platform threads on throughput — the correct, informative result.