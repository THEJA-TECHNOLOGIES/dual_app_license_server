# Built only in GitHub Actions, from the jar the Maven step just produced.
# No secrets here: pass them at `docker run -e ...` (see CLAUDE.md).
FROM eclipse-temurin:25-jre

WORKDIR /app
COPY target/dual-license-server-*.jar app.jar

# Run as an unprivileged user.
USER 10001

# 8080 = public API, 8081 = management/health (keep internal).
EXPOSE 8080 8081

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
