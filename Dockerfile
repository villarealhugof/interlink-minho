FROM node:22-alpine AS web-build

WORKDIR /workspace/web

COPY web/package*.json ./
RUN npm ci

COPY web/ ./
RUN npm run build

FROM maven:3.9.9-eclipse-temurin-21 AS build

WORKDIR /app

COPY pom.xml .
COPY src src
COPY --from=web-build /workspace/src/main/resources/web src/main/resources/web
COPY exemplos exemplos
COPY dados dados
COPY assets assets

RUN mvn -B verify dependency:copy-dependencies -DincludeScope=runtime

FROM eclipse-temurin:21-jre

WORKDIR /app

COPY --from=build /app/target/classes classes
COPY --from=build /app/target/dependency lib
COPY --from=build /app/dados dados
COPY --from=build /app/exemplos exemplos
COPY --from=build /app/assets assets

ENTRYPOINT ["java", "-cp", "classes:lib/*", "pt.interlink.Pipeline"]

CMD ["b1"]
