FROM maven:3.9.9-eclipse-temurin-21 AS build

WORKDIR /app

COPY pom.xml .
COPY src src
COPY exemplos exemplos
COPY dados dados

RUN mvn -B verify dependency:copy-dependencies -DincludeScope=runtime

FROM eclipse-temurin:21-jre

WORKDIR /app

COPY --from=build /app/target/classes classes
COPY --from=build /app/target/dependency lib
COPY --from=build /app/dados dados
COPY --from=build /app/exemplos exemplos

ENTRYPOINT ["java", "-cp", "classes:lib/*", "pt.interlink.Pipeline"]

CMD ["b1"]