FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY . .
RUN ./gradlew --no-daemon build -x test

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /src/build/quarkus-app/ /app/
EXPOSE 8080
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75.0","-jar","/app/quarkus-run.jar"]
