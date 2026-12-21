FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src src
RUN mvn -B -DskipTests package dependency:copy-dependencies
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/classes classes
COPY --from=build /app/target/test-classes test-classes
COPY --from=build /app/target/dependency lib
COPY --from=build /app/src src
EXPOSE 8080
CMD ["java","-cp","classes:lib/*","ffn.Main"]
