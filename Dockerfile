# syntax=docker/dockerfile:1
# Build stage: Maven compiles Java and packages the frontend/resources into one executable jar.
FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
COPY src ./src
# Optional session proxy settings/CA are mounted only for the build and never copied to the runtime.
RUN --mount=type=secret,id=maven_settings --mount=type=secret,id=proxy_ca \
    set -eu; \
    if [ -f /run/secrets/proxy_ca ]; then \
      cp "$JAVA_HOME/lib/security/cacerts" /tmp/build-cacerts; \
      keytool -importcert -noprompt -alias build-proxy -file /run/secrets/proxy_ca -keystore /tmp/build-cacerts -storepass changeit; \
      export MAVEN_OPTS="-Djavax.net.ssl.trustStore=/tmp/build-cacerts -Djavax.net.ssl.trustStorePassword=changeit"; \
    fi; \
    if [ -f /run/secrets/maven_settings ]; then \
      mvn -B -s /run/secrets/maven_settings -DskipTests package; \
    else mvn -B -DskipTests package; fi
# Runtime stage: keep only Java and the built jar, and run as a non-root user.
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build --chown=10001:10001 /build/target/banking-1.0.0.jar /app/banking.jar
USER 10001:10001
ENV BANK_BIND_ADDRESS=0.0.0.0 BANK_HTTP_PORT=8080
EXPOSE 8080
CMD ["java", "-jar", "/app/banking.jar", "--web"]
