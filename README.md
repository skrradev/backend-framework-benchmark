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

## Deploy Java

Each Java project owns its own Ansible playbook with two local roles:

- `prepare` - creates the app user/group, deployment directory, `.env`, and systemd service.
- `deploy` - checks the prepared directory exists, builds the project, copies the binary, and starts/restarts the service.

```bash
ansible-playbook -i host.example.com, java/spring-mvc/ansible/playbook.yml
ansible-playbook -i host.example.com, java/spring-mvc-virtual-threads/ansible/playbook.yml
ansible-playbook -i host.example.com, java/quarkus-rest/ansible/playbook.yml
ansible-playbook -i host.example.com, java/quarkus-rest-virtual-threads/ansible/playbook.yml
```

Override deployment values with `-e`, for example:

```bash
ansible-playbook -i host.example.com, java/spring-mvc/ansible/playbook.yml \
  -e db_host=10.0.0.10 \
  -e db_name=bench \
  -e db_user=bench \
  -e db_pass=bench \
  -e pool_size=50
```

Each project deploys under `/opt/backend-framework-benchmark/<app-name>/`. The
`prepare` role renders `.env` next to the deployed binary.

Run only one phase with role tags:

```bash
ansible-playbook -i host.example.com, java/spring-mvc/ansible/playbook.yml --tags prepare
ansible-playbook -i host.example.com, java/spring-mvc/ansible/playbook.yml --tags deploy
```

See each project's `ansible/README.md` for app-specific service names, deployment
paths, variables, `.env` contents, and commands.
