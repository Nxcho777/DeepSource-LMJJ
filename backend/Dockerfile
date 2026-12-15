ARG JAVA_IMAGE=eclipse-temurin:17-jre-jammy
FROM ${JAVA_IMAGE} AS extract

WORKDIR /build
COPY application.jar ./application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination layers

FROM ${JAVA_IMAGE}

WORKDIR /opt/deepsource
COPY --from=extract /build/layers/dependencies/ ./
COPY --from=extract /build/layers/spring-boot-loader/ ./
COPY --from=extract /build/layers/snapshot-dependencies/ ./
COPY --from=extract /build/layers/application/ ./

ENV SERVER_ADDRESS=0.0.0.0 PORT=8080
EXPOSE 8080
USER 10001:10001
ENTRYPOINT ["java", "-jar", "application.jar"]
