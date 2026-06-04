# Task: Build `quarkus-rest` benchmark app

Build the Quarkus side of a Spring MVC vs Quarkus REST benchmark. This app must be
**blocking / imperative** (Quarkus REST endpoints dispatched to the worker pool,
plain JDBC via Agroal) — deliberately *not* reactive. It mirrors the `spring-mvc`
app endpoint-for-endpoint, so every config knob marked `MATCH` must be identical to
the Spring side or the comparison is invalid.

## Hard constraints (do NOT violate)

- **Quarkus REST** (the `rest` extension), endpoints marked **`@Blocking`** so they
  run on the worker thread pool (Vert.x/Netty I/O core, blocking handlers). Do NOT
  return `Uni`/`Multi`/`CompletionStage` — no reactive endpoints.
- **Plain JDBC via Agroal**, using the **`quarkus.datasource.jdbc.url`** datasource.
  Do NOT use `quarkus.datasource.reactive.url`. Do NOT use Hibernate ORM or Panache —
  use raw SQL through an injected `AgroalDataSource` to mirror Spring's `JdbcClient`.
- Java **25**, **Gradle** build, **Quarkus 3.31+** (first version with full Java 25
  support; 3.27 LTS does not qualify).
- Two HTTP endpoints only: `/hello` and `/users/{id}`. Payloads byte-identical to the
  Spring app (same JSON shape, field names, order).
- This app is the **platform worker-thread** Quarkus REST variant only. Do not add a
  virtual-thread switch here; the virtual-thread implementation belongs in the
  separate `java/quarkus-rest-virtual-threads` app.

## Asymmetries vs the Spring app (expected, document on camera)

- I/O core: Spring MVC → Tomcat; Quarkus REST → Vert.x/Netty + worker pool. Both are
  "blocking" from the programming model, but the server underneath differs.
- Spring's virtual-thread mode is controlled by a runtime flag on the same app. Quarkus
  virtual threads are represented as a separate app folder
  (`java/quarkus-rest-virtual-threads`) so this task stays strictly worker-threaded.
- Endpoint paths for ops differ: health `/q/health/ready`, metrics `/q/metrics`
  (Spring uses `/actuator/health`, `/actuator/prometheus`). The readiness gate and the
  Prometheus scrape config must target the right paths per app.

## Prerequisites

```bash
sdk install java 25-tem        # SAME JDK build as the Spring app
sdk install quarkus            # Quarkus CLI
java -version                  # must report 25
quarkus --version              # ensure 3.31+ (Java 25 support); else: quarkus update
```

## Step 1 — Scaffold via Quarkus CLI

```bash
quarkus create app com.bench:quarkus-rest \
  --gradle \
  --java=25 \
  --extension=rest,rest-jackson,jdbc-postgresql,agroal,smallrye-health,micrometer-registry-prometheus
cd quarkus-rest
# If the CLI default stream is < 3.31, pin it:
#   quarkus create app ... --platform-bom=io.quarkus.platform:quarkus-bom:3.31.x
```

Extension rationale: `rest` + `rest-jackson` = Quarkus REST with JSON; `jdbc-postgresql`
+ `agroal` = blocking JDBC + connection pool; `smallrye-health` = `/q/health`;
`micrometer-registry-prometheus` = `/q/metrics` (Agroal pool, JVM, GC metrics).

Confirm the Gradle Java 25 toolchain in `build.gradle`:
```groovy
java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }
```

## Step 2 — Endpoints

**`GET /hello`** — no DB, pure framework/serialization. Identical payload to Spring:
```java
public record Hello(String message) {}

@Path("/hello")
@Blocking                              // worker pool (matches this app's model)
public class HelloResource {
    @GET @Produces(MediaType.APPLICATION_JSON)
    public Hello hello() { return new Hello("hello"); }   // -> {"message":"hello"}
}
```

**`GET /users/{id}`** — single-row PK lookup over plain JDBC (Agroal), blocking:
```java
public record User(long id, String name, String email, Instant createdAt) {}

@Path("/users")
@Blocking
public class UserResource {
    @Inject AgroalDataSource ds;

    @GET @Path("/{id}") @Produces(MediaType.APPLICATION_JSON)
    public Response get(@PathParam("id") long id) throws Exception {
        try (var c = ds.getConnection();
             var ps = c.prepareStatement(
                 "SELECT id, name, email, created_at FROM users WHERE id = ?")) {
            ps.setLong(1, id);
            try (var rs = ps.executeQuery()) {
                if (!rs.next()) return Response.status(404).build();
                var u = new User(rs.getLong("id"), rs.getString("name"),
                                 rs.getString("email"),
                                 rs.getTimestamp("created_at").toInstant());
                return Response.ok(u).build();
            }
        }
    }
}
```
Same query, same shape as Spring. No ORM, no caching, no projections.

## Step 3 — Database schema + seed

Apply the **identical** schema and seed used by the Spring app to this app's Postgres
(`quarkus-db`), so both lookups are equivalent indexed hits:
```sql
CREATE TABLE IF NOT EXISTS users (
  id          BIGINT PRIMARY KEY,
  name        TEXT NOT NULL,
  email       TEXT NOT NULL,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
-- seed ~10,000 rows (ids 1..10000)
```
Since we are NOT using Hibernate, apply this out-of-band (psql or a Flyway extension);
there is no automatic `import.sql`. The load generator requests random ids in [1,10000].

## Step 4 — Configuration (`application.properties`)

```properties
quarkus.http.port=8080

# --- Datasource: BLOCKING JDBC via Agroal (NOT reactive) ---
quarkus.datasource.db-kind=postgresql
quarkus.datasource.username=${DB_USER:bench}
quarkus.datasource.password=${DB_PASS:bench}
quarkus.datasource.jdbc.url=jdbc:postgresql://${DB_HOST:localhost}:5432/${DB_NAME:bench}
quarkus.datasource.devservices.enabled=false        # use the real external Postgres

# --- Agroal pool: pin a FIXED pool (MATCH Hikari maximum-pool-size) ---
quarkus.datasource.jdbc.max-size=${POOL_SIZE:50}     # MATCH
quarkus.datasource.jdbc.min-size=${POOL_SIZE:50}     # = max => fixed pool
quarkus.datasource.jdbc.initial-size=${POOL_SIZE:50}
quarkus.datasource.jdbc.acquisition-timeout=PT3S     # MATCH Hikari connection-timeout (3000ms)
quarkus.datasource.jdbc.max-lifetime=PT10M           # MATCH Hikari max-lifetime (600000ms)

# --- Observability ---
quarkus.micrometer.export.prometheus.enabled=true    # /q/metrics
# /q/health/ready and /q/health/live exposed by smallrye-health
```

Postgres `max_connections` must comfortably exceed `POOL_SIZE * replicas` + headroom,
matching the Spring side's database config.

## Step 5 — JVM flags (pin identically on both apps)

```
-XX:MaxRAMPercentage=75.0   # same value as the Spring app
# Default G1 GC on both. Same JDK 25 build on both.
```

## Step 6 — Thread model

Keep this app on Quarkus REST worker threads:

```java
@Path("/users")
@Blocking
public class UserResource { ... }
```

Do not replace `@Blocking` with `@RunOnVirtualThread` in this app. The virtual-thread
Quarkus implementation is a separate benchmark app under
`java/quarkus-rest-virtual-threads`, with its own task, build, artifact, and
verification.

## Step 7 — Containerize (Docker) — optional systemd note

Quarkus Gradle build produces a fast-jar layout under `build/quarkus-app/`:
```dockerfile
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY . .
RUN ./gradlew --no-daemon build -x test

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /src/build/quarkus-app/ /app/
EXPOSE 8080
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75.0","-jar","/app/quarkus-run.jar"]
```
For bare EC2 + systemd (matching the AP harness): ship the `quarkus-app/` dir and
`ExecStart=/usr/bin/java -XX:MaxRAMPercentage=75.0 -jar /opt/quarkus-rest/quarkus-run.jar`,
same env vars, on its own instance separate from the load client.

## Acceptance criteria

1. `./gradlew build` succeeds on Java 25 with Quarkus 3.31+; app connects to Postgres.
2. `GET /hello` → `200 {"message":"hello"}` (identical bytes to Spring).
3. `GET /users/1` → `200` with the row; `GET /users/999999` → `404`.
4. `/q/health/ready` is `UP`; `/q/metrics` exposes `agroal_*` pool metrics, `jvm_gc_*`,
   and JVM memory metrics.
5. Handlers run on Quarkus worker threads via `@Blocking`. There is no
   `@RunOnVirtualThread` usage in this app.
6. No reactive types anywhere (no `Uni`/`Multi`, no reactive datasource, no Hibernate).

## Matched values to lock with the Spring app before running

- `POOL_SIZE` (Agroal `max-size` == Hikari `maximum-pool-size`).
- Per-app CPU/memory limits (suggest cpu:2, mem:1Gi on BOTH; 256Mi is too tight for
  Spring Boot — keep them equal whatever you pick).
- `-XX:MaxRAMPercentage`, GC, and JDK 25 build identical.
- Warm up both ~5 min before the measurement window; exclude warmup from final numbers.
- Expectation: on `/users/{id}` the pool is the concurrency ceiling. Compare this
  worker-thread app against the separate virtual-thread app when that app is built.
