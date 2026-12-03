FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY . .
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew && ./gradlew --no-daemon :app:installDist

FROM eclipse-temurin:21-jre
WORKDIR /opt/mindtrace
RUN groupadd --system mindtrace && useradd --system --gid mindtrace --home-dir /opt/mindtrace mindtrace
COPY --from=build --chown=mindtrace:mindtrace /workspace/app/build/install/app/ ./
USER mindtrace
EXPOSE 8080
ENTRYPOINT ["/opt/mindtrace/bin/app"]
