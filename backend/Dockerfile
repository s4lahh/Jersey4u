# =========================================================================
# Stage 1: Build Stage (Compiles Java code and builds the executable JAR)
# =========================================================================
FROM maven:3.9-eclipse-temurin-17 AS builder

WORKDIR /build

# Cache Maven dependencies layer
COPY pom.xml .
RUN mvn dependency:go-offline -B

# Copy application source code and compile
COPY src ./src
RUN mvn clean package -DskipTests -B

# =========================================================================
# Stage 2: Lean Runtime Stage (JRE only - eliminates 80%+ image bloat)
# =========================================================================
FROM eclipse-temurin:17-jre-alpine AS runtime

WORKDIR /app

# Run as non-root user for enterprise container security
RUN addgroup -S spring && adduser -S spring -G spring
USER spring:spring

# Copy only the compiled JAR artifact from builder stage
COPY --from=builder /build/target/*.jar app.jar

# Expose Spring Boot web port
EXPOSE 8081

# JVM flags optimized for container memory constraints
ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-jar", "app.jar"]
