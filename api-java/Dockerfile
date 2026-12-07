# Build from the repository root:  docker build -f api-java/Dockerfile .
# (The shared models.yaml in api/app/ and the regression fixtures are copied in.)
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY api/app/models.yaml api/app/models.yaml
COPY api-java/gradlew api-java/settings.gradle.kts api-java/build.gradle.kts api-java/
COPY api-java/gradle api-java/gradle
RUN cd api-java && ./gradlew --no-daemon -q dependencies > /dev/null
COPY api-java/src api-java/src
RUN cd api-java && ./gradlew --no-daemon -q bootJar -x test

FROM eclipse-temurin:21-jre
RUN useradd --uid 10001 --create-home appuser && mkdir -p /srv/api-java/var /srv/regression/reports
WORKDIR /srv/api-java
COPY --from=build /src/api-java/build/libs/*.jar app.jar
COPY regression /srv/regression
RUN chown -R appuser /srv/api-java/var /srv/regression/reports
USER appuser
ENV PORT=8080 REGRESSION_DIR=/srv/regression AUDIT_DB_PATH=/srv/api-java/var/audit-java.db
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=3s --retries=8 CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080 && printf 'GET /health HTTP/1.0\\r\\n\\r\\n' >&3 && grep -q '200' <&3"]
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
