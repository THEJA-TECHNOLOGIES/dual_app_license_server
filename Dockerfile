# Built only in GitHub Actions, from the jar the Maven step just produced.
# No secrets here: pass them at `docker run -e ...` (see CLAUDE.md).
FROM eclipse-temurin:25-jre

WORKDIR /app
COPY target/dual-license-server-*.jar app.jar

# New Relic agent (unpacked by Maven) and its one config file for every server; the license key and
# app name come from the environment. Without NEW_RELIC_LICENSE_KEY the agent stays off.
COPY target/newrelic/newrelic.jar src/main/resources/newrelic.yml newrelic/

# Run as an unprivileged user.
USER 10001

# 8080 = public API, 8081 = management/health (keep internal).
EXPOSE 8080 8081

ENTRYPOINT ["java", "-javaagent:/app/newrelic/newrelic.jar", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
