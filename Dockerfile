FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src src
COPY exemplos exemplos
COPY dados/amostra.json dados/amostra.json
RUN mvn -B verify dependency:copy-dependencies -DincludeScope=runtime

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/classes classes
COPY --from=build /app/target/dependency lib
COPY dados/amostra.json dados/amostra.json
ENTRYPOINT ["java", "-cp", "classes:lib/*", "pt.interlink.Pipeline"]
CMD ["b1"]
