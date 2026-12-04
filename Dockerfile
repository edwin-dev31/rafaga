FROM eclipse-temurin:25-jdk-noble AS build
WORKDIR /workspace

COPY gradlew gradlew
COPY gradle gradle
COPY settings.gradle build.gradle ./
COPY modules modules
COPY src src
RUN chmod +x gradlew && ./gradlew --no-daemon --console=plain bootJar

FROM eclipse-temurin:25-jre-noble
RUN apt-get update \
  && apt-get install -y --no-install-recommends wget \
  && rm -rf /var/lib/apt/lists/* \
  && groupadd -r rafaga && useradd -r -g rafaga rafaga
WORKDIR /app
COPY --from=build --chown=rafaga:rafaga /workspace/build/libs/*.jar /app/rafaga-backend.jar
COPY --chown=rafaga:rafaga deploy/docker/entrypoint.sh /usr/local/bin/rafaga-entrypoint
RUN chmod 0555 /usr/local/bin/rafaga-entrypoint
USER rafaga
EXPOSE 3117
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
  CMD wget -q -O /dev/null http://127.0.0.1:3117/actuator/health/liveness || exit 1
ENTRYPOINT ["/usr/local/bin/rafaga-entrypoint"]
