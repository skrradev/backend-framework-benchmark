# Java Framework Benchmark

Monorepo for benchmarking Java HTTP frameworks with matched endpoint contracts,
runtime flags, database access patterns, and load-test inputs.

## Apps

- `apps/spring-mvc` - Spring Boot 4, Spring MVC on Tomcat, JDBC/HikariCP.
- `apps/spring-mvc-virtual-threads` - Spring Boot 4, Spring MVC on virtual threads, JDBC/HikariCP.
- `apps/quarkus-rest` - Quarkus 3, Quarkus REST, JDBC/Agroal.
- `apps/quarkus-rest-virtual-threads` - Quarkus 3, Quarkus REST on virtual threads, JDBC/Agroal.

## Layout

- `apps/` - benchmark applications.
- `k6/` - load-test scripts.
- `scripts/` - build, package, deploy, and run helpers.
- `results/` - benchmark output, ignored by Git except directory placeholders.
- `docs/` - benchmark plan and API contract.

## Build

Build the implemented Spring MVC app from the root:
Build all implemented apps from the root:

```bash
apps/spring-mvc/gradlew -p . buildAll
```

Build an individual app:

```bash
cd apps/spring-mvc
./gradlew bootJar
```

```bash
cd apps/spring-mvc-virtual-threads
./gradlew bootJar
```

```bash
cd apps/quarkus-rest
./gradlew build
```

```bash
cd apps/quarkus-rest-virtual-threads
./gradlew build
```

Use the app-local Gradle wrappers until a shared root wrapper is added.
