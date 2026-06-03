# Java Framework Benchmark

Monorepo for benchmarking Java HTTP frameworks with matched endpoint contracts,
runtime flags, database access patterns, and load-test inputs.

## Apps

- `apps/spring-mvc` - Spring Boot 4, Spring MVC on Tomcat, JDBC/HikariCP.
- `apps/spring-mvc-virtual-threads` - reserved for virtual-thread comparison notes or variants.
- `apps/quarkus-rest` - reserved for the Quarkus REST implementation.
- `apps/quarkus-rest-virtual-threads` - reserved for virtual-thread comparison notes or variants.

## Layout

- `apps/` - benchmark applications.
- `k6/` - load-test scripts.
- `scripts/` - build, package, deploy, and run helpers.
- `results/` - benchmark output, ignored by Git except directory placeholders.
- `docs/` - benchmark plan and API contract.

## Build

Build the implemented Spring MVC app from the root:

```bash
cd apps/spring-mvc
./gradlew bootJar
```

The root Gradle settings include `apps:spring-mvc` for monorepo discovery. Use the
app-local Gradle wrapper until a shared root wrapper is added.
