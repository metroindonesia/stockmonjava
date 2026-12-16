# Stage 1: Build JAR with Gradle + JDK 21
FROM eclipse-temurin:21-jdk-jammy AS builder
WORKDIR /workspace

COPY gradlew settings.gradle build.gradle ./
COPY gradle ./gradle
RUN chmod +x ./gradlew && ./gradlew dependencies --no-daemon || true

COPY src ./src
RUN ./gradlew bootJar --no-daemon

# Stage 2: Minimal Headless Linux Runtime (JRE 21)
FROM eclipse-temurin:21-jre-jammy
WORKDIR /app

RUN apt-get update && apt-get install -y --no-install-recommends fontconfig fonts-dejavu-core \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --create-home --uid 10001 stockmon \
    && mkdir -p /app/data/tmp \
    && chown -R stockmon:stockmon /app

COPY --from=builder /workspace/build/libs/StockMonJava-1.0.0.jar /app/StockMonJava-1.0.0.jar

USER stockmon
ENV SERVER_ADDRESS=0.0.0.0 \
    SERVER_PORT=5810 \
    APP_DATA_DIR=/app/data \
    JAVA_TOOL_OPTIONS="-Djava.awt.headless=true -Dorg.sqlite.tmpdir=/app/data/tmp"

EXPOSE 5810
ENTRYPOINT ["java", "-jar", "/app/StockMonJava-1.0.0.jar"]
