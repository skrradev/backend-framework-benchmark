# Task: Build `quarkus-rest-virtual-threads` benchmark app

A standalone, fixed-purpose project in the benchmark monorepo. This is the Quarkus app
whose endpoints run on **virtual threads** (`@RunOnVirtualThread`), over **plain
blocking JDBC** via Agroal. It is one of four sibling apps (the others: `spring-mvc`,
`spring-mvc-virtual-threads`, `quarkus-rest`); they must stay identical except for
framework and thread model. Never toggle thread models at runtime — this project is
virtual-threads-only.

Monorepo context: lives in `benchmark/quarkus-rest-virtual-threads/`. Dependency
versions come from the root `gradle/libs.versions.toml` (single source of truth for
Java 25, Quarkus, driver, Micrometer). Records/SQL (and the JDBC service) come from the
shared `common` module. Schema/seed come from `benchmark/db/`.

## Hard constraints (do NOT violate)

- **Quarkus REST** (`rest` extension). Endpoints marked **`@RunOnVirtualThread`** so each
  request is handled on a virtual thread. Do NOT return `Uni`/`Multi`/`CompletionStage`
  (no reactive endpoints) and do NOT use `@Blocking` here.
- **Plain JDBC via Agroal**, using `quarkus.datasource.jdbc.url`. Do NOT use
  `quarkus.datasource.reactive.url`. Do NOT use Hibernate ORM or Panache — raw SQL via an
  injected `AgroalDataSource`, to mirror Spring's `JdbcClient`.
- Java **25**, **Gradle**, **Quarkus 3.31+** (first version with full Java 25 support).
- Two endpoints only: `/hello` and `/users/{id}`. Payloads byte-identical across all four
  apps (same JSON shape, field names, order).

Notes vs the other apps: Quarkus REST sits on Vert.x/Netty; Spring MVC on Tomcat. Ops
paths differ from Spring — health `/q/health/ready`, metrics `/q/metrics`. The only
intended difference from `quarkus-rest` (blocking) is `@RunOnVirtualThread` instead of
`@Blocking`; everything else must match.

## Step 1 — Scaffold via Quarkus CLI

```bash
quarkus create app com.bench:quarkus-rest-virtual-threads \
  --gradle \
  --java=25 \
  --extension=rest,rest-jackson,jdbc-postgresql,agroal,smallrye-health,micrometer-registry-prometheus
cd quarkus-rest-virtual-threads
# If CLI default stream < 3.31:
#   quarkus create app ... --platform-bom=io.quarkus.platform:quarkus-bom:3.31.x
```

Extension rationale: `rest` + `rest-jackson` = Quarkus REST with JSON; `jdbc-postgresql`
+ `agroal` = blocking JDBC + connection pool; `smallrye-health` = `/q/health`;
`micrometer-registry-prometheus` = `/q/metrics` (Agroal pool, JVM, GC metrics).

Pin the Java 25 toolchain in `build.gradle`:
```groovy
java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }
```

## Step 2 — Endpoints (on virtual threads)

```java
public record Hello(String message) {}

@Path("/hello")
@RunOnVirtualThread
public class HelloResource {
    @GET @Produces(MediaType.APPLICATION_JSON)
    public Hello hello() { return new Hello("hello"); }   // -> {"message":"hello"}
}
```

```java
public record User(long id, String name, String email, Instant createdAt) {}

@Path("/users")
@RunOnVirtualThread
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
                return Response.ok(new User(rs.getLong("id"), rs.getString("name"),
                    rs.getString("email"), rs.getTimestamp("created_at").toInstant())).build();
            }
        }
    }
}
```
Import: `import io.smallrye.common.annotation.RunOnVirtualThread;`. Same query and shape
as the other apps. No ORM, no caching, no projections.

## Step 3 — Database (shared schema)

Apply the identical `benchmark/db/schema.sql` + seed (~10,000 rows, ids 1..10000) to this
app's Postgres out-of-band (psql or a Flyway extension) — there is no Hibernate
`import.sql`.
```sql
CREATE TABLE IF NOT EXISTS users (
  id BIGINT PRIMARY KEY, name TEXT NOT NULL, email TEXT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
```
The load generator requests random ids in [1,10000].

## Step 4 — Configuration (`application.properties`)

Every `MATCH` value must be identical across all four apps.

```properties
quarkus.http.port=8080

quarkus.datasource.db-kind=postgresql
quarkus.datasource.username=${DB_USER:bench}
quarkus.datasource.password=${DB_PASS:bench}
quarkus.datasource.jdbc.url=jdbc:postgresql://${DB_HOST:localhost}:5432/${DB_NAME:bench}
quarkus.datasource.devservices.enabled=false        # use the real external Postgres

# Agroal pool: fixed (MATCH Hikari maximum-pool-size on the Spring apps)
quarkus.datasource.jdbc.max-size=${POOL_SIZE:50}     # MATCH
quarkus.datasource.jdbc.min-size=${POOL_SIZE:50}     # = max => fixed
quarkus.datasource.jdbc.initial-size=${POOL_SIZE:50}
quarkus.datasource.jdbc.acquisition-timeout=PT3S     # MATCH Hikari connection-timeout
quarkus.datasource.jdbc.max-lifetime=PT10M           # MATCH Hikari max-lifetime

quarkus.micrometer.export.prometheus.enabled=true    # /q/metrics
```
Postgres `max_connections` must exceed `POOL_SIZE * replicas` + headroom (same as the
other apps). No virtual-thread-specific config is required — `@RunOnVirtualThread` works
on JDK 21+.

## Step 5 — JVM flags (identical across all four apps)

```
-XX:MaxRAMPercentage=75.0   # default G1 GC; same JDK 25 build everywhere
```

## Step 6 — Required virtual-thread pinning check (Quarkus + Java 25)

JEP 491 (Java 25) fixes `synchronized` pinning, but the Quarkus team flagged a
**class-loading pinning case** on Java 25. Before the numbers are trustworthy, verify no
pinning using Quarkus's virtual-thread testing support (`@ShouldNotPin` / the VT test
framework). If pinning shows up under load, the results are invalid until resolved.

## Step 7 — Containerize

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
systemd alternative: ship `quarkus-app/`,
`ExecStart=/usr/bin/java -XX:MaxRAMPercentage=75.0 -jar /opt/quarkus-rest-virtual-threads/quarkus-run.jar`,
on its own instance separate from the load client.

## Acceptance criteria

1. `./gradlew build` succeeds on Java 25 / Quarkus 3.31+; app connects to Postgres.
2. `GET /hello` -> `200 {"message":"hello"}` (identical bytes to the other apps).
3. `GET /users/1` -> `200` with the row; `GET /users/999999` -> `404`.
4. `/q/health/ready` is `UP`; `/q/metrics` exposes `agroal_*`, `jvm_gc_*`, JVM memory.
5. Under load, handlers run on **virtual threads** (verify by thread name) and the VT
   pinning test passes.
6. No reactive types, no Hibernate, no `@Blocking`.
7. Differs from `quarkus-rest` only by `@RunOnVirtualThread` (vs `@Blocking`) — no other
   source or config differences.

## Run-phase reminders

- Warm up ~5 min with the same traffic before measuring (JIT applies); exclude warmup.
- Expectation: `/hello` does no blocking I/O, so virtual threads give no benefit there.
  On `/users/{id}` the fixed Agroal pool is the concurrency ceiling, so virtual threads
  will likely match worker threads on throughput — the correct, informative result.