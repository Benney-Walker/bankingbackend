# Two stages: build the jar with the Maven wrapper, then run it on a slim JRE.

# ---- Build ----
FROM eclipse-temurin:17-jdk AS build
WORKDIR /workspace

# Dependencies first, so they stay cached until pom.xml changes.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline

COPY src/ src/
RUN ./mvnw -B -q package -DskipTests \
    && cp "$(ls target/bankingbackend-*.jar | grep -v plain | head -n 1)" app.jar

# ---- Run ----
FROM eclipse-temurin:17-jre
WORKDIR /app

# Never run as root.
RUN groupadd --system app && useradd --system --gid app --no-create-home app
COPY --from=build --chown=app:app /workspace/app.jar app.jar
USER app

# Size the heap from the container's memory limit; override with JAVA_OPTS.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0"

# Railway sets PORT; elsewhere the app listens on 8080.
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -Dserver.port=${PORT:-8080} -jar /app/app.jar"]
