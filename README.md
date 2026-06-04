# Backend Framework Benchmark

Monorepo for benchmarking backend HTTP frameworks with matched endpoint contracts,
runtime flags, database access patterns, and load-test inputs.

## Layout

- `java/spring-mvc` - Spring Boot 4, Spring MVC on Tomcat, JDBC/HikariCP.
- `java/spring-mvc-virtual-threads` - Spring Boot 4, Spring MVC on virtual threads, JDBC/HikariCP.
- `java/quarkus-rest` - Quarkus 3, Quarkus REST, JDBC/Agroal.
- `java/quarkus-rest-virtual-threads` - Quarkus 3, Quarkus REST on virtual threads, JDBC/Agroal.
- `rust/` - reserved for Axum, Hyper, and Actix Web benchmark apps.
- `go/` - reserved for net/http, Chi, Gin, and Fiber benchmark apps.
- `k6/` - load-test scripts.
- `docs/` - benchmark plan, API contract, and methodology.

## Build Java

Build each Java app with its own Gradle wrapper:

```bash
cd java/spring-mvc
./gradlew bootJar
```

```bash
cd java/spring-mvc-virtual-threads
./gradlew bootJar
```

```bash
cd java/quarkus-rest
./gradlew build
```

```bash
cd java/quarkus-rest-virtual-threads
./gradlew build
```

Each project owns its own build files and Gradle wrapper. There is no root Gradle build.
