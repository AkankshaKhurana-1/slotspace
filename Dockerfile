# Builds the application and packs it with a Java runtime. No secret goes in.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -B -ntp dependency:go-offline
COPY src src
# Tests run in CI ("mvn verify" needs PostgreSQL), not here.
RUN mvn -B -ntp -DskipTests package \
 && java -Djarmode=tools -jar target/slotspace-*.jar extract --layers --launcher --destination /app

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 --create-home slotspace \
 && mkdir -p /data/files && chown slotspace /data/files
WORKDIR /app
COPY --from=build /app/dependencies/ ./
COPY --from=build /app/spring-boot-loader/ ./
COPY --from=build /app/snapshot-dependencies/ ./
COPY --from=build /app/application/ ./
USER slotspace
ENV SPRING_PROFILES_ACTIVE=prod SLOTSPACE_STORAGE_PATH=/data/files LC_ALL=C.UTF-8
VOLUME /data/files
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=4 \
  CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080 && printf "GET /actuator/health HTTP/1.0\r\n\r\n" >&3 && grep -q "\"UP\"" <&3'
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-XX:+ExitOnOutOfMemoryError", "org.springframework.boot.loader.launch.JarLauncher"]
