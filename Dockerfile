FROM maven:3.9-eclipse-temurin-17 AS build

WORKDIR /workspace
COPY pom.xml deploy/maven-settings.xml ./
# Tải thư viện từ bản sao trước, hỏng thì chuyển sang Maven Central.
RUN mvn -B -q -s maven-settings.xml dependency:go-offline || (sleep 20 && mvn -B -q dependency:go-offline)
COPY src ./src
RUN (mvn -B -s maven-settings.xml -DskipTests package || mvn -B -DskipTests package) \
    && java -Djarmode=tools -jar target/iceenglish-0.0.1-SNAPSHOT.jar extract --destination /workspace/app \
    && mv /workspace/app/iceenglish-0.0.1-SNAPSHOT.jar /workspace/app/app.jar

FROM eclipse-temurin:17-jre-jammy

RUN useradd --system --uid 10001 --create-home app
COPY --from=build --chown=app:app /workspace/app /app
WORKDIR /app
USER app

# Ghi sẵn class cache (AppCDS) để khởi động nhanh hơn. Bước này không cần database; các giá trị chỉ là giả,
# dùng trong đúng lệnh RUN này và không được lưu thành biến môi trường của image.
RUN SPRING_PROFILES_ACTIVE=prod,cloudrun APP_CORS_ALLOWED_ORIGINS=http://localhost \
    DB_URL=jdbc:postgresql://127.0.0.1:1/none DB_USERNAME=none DB_PASSWORD=none \
    JWT_SECRET=0000000000000000000000000000000000000000000000000000000000000000 \
    java -XX:ArchiveClassesAtExit=/app/app.jsa -Dspring.context.exit=onRefresh \
    -Dspring.jpa.hibernate.ddl-auto=none -Dspring.flyway.enabled=false \
    -Dspring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false \
    -jar app.jar

# 60% của 1 GB cho heap, phần còn lại cho metaspace, luồng và bộ đệm.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=60.0"

EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java -XX:SharedArchiveFile=/app/app.jsa $JAVA_OPTS -jar /app/app.jar"]
