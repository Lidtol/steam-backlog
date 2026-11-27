# Imagen de la app completa: el Angular compilado va dentro del .jar y lo sirve Spring Boot, así la web y la API
# están en el mismo origen (sin CORS y con la cookie de sesión funcionando igual que con ./dev.sh).
# Tres etapas para que la imagen final lleve solo el JRE y el .jar, sin Node, Maven ni el código fuente.

# 1. Front: el build de Angular se escribe en ../backend/src/main/resources/static (angular.json), por eso se
#    respeta la misma estructura de carpetas que en el repositorio.
FROM node:24-alpine AS front
WORKDIR /src/frontend
# Primero solo las dependencias: mientras no cambie package-lock.json, Docker reutiliza esta capa.
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npx ng build

# 2. Back: el .jar con el front ya dentro. Sin tests: los pasa la CI en cada pull request y aquí solo alargarían
#    cada build (y los de MySQL necesitan Docker dentro de Docker).
FROM eclipse-temurin:21-jdk AS back
WORKDIR /src/backend
COPY backend/.mvn/ .mvn/
COPY backend/mvnw backend/pom.xml ./
RUN ./mvnw -B -q dependency:go-offline
COPY backend/src/ src/
COPY --from=front /src/backend/src/main/resources/static/ src/main/resources/static/
RUN ./mvnw -B -q package -DskipTests

# 3. Lo que se ejecuta: solo el JRE, con un usuario sin privilegios por si alguien llegara a colarse en la app.
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S app && adduser -S app -G app
WORKDIR /app
COPY --from=back /src/backend/target/steam-backlog-*.jar app.jar
USER app
ENV SPRING_PROFILES_ACTIVE=prod
EXPOSE 3000
ENTRYPOINT ["java", "-jar", "app.jar"]
