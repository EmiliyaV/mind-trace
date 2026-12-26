FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY . .
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew && ./gradlew --no-daemon :ai-service:installDist

FROM eclipse-temurin:21-jre
WORKDIR /opt/mindtrace
RUN groupadd --system mindtrace && useradd --system --gid mindtrace --home-dir /opt/mindtrace mindtrace
COPY --from=build --chown=mindtrace:mindtrace /workspace/ai-service/build/install/ai-service/ ./
USER mindtrace
EXPOSE 9090
ENTRYPOINT ["/opt/mindtrace/bin/ai-service"]
