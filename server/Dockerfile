# MedStore Cloud API server
# Build the jar first:  mvn -pl common,server -am package -DskipTests
FROM eclipse-temurin:17-jre

RUN useradd --system --uid 10001 medstore
WORKDIR /app
COPY target/medstore-server.jar /app/medstore-server.jar
USER medstore

ENV PORT=8080
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=40s \
  CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/${PORT}' || exit 1

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/medstore-server.jar"]
