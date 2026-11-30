# Compila con la imagen oficial de Maven (trae Maven y el JDK 17): sin apt-get, el build no depende de los servidores de
# paquetes de Ubuntu (30/11/2026: archive.ubuntu.com inalcanzable desde producción tumbó el despliegue de la 0.9.50).
# Las dependencias van en su propia capa: solo se vuelven a bajar si cambia el pom.xml.
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B package -DskipTests

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
