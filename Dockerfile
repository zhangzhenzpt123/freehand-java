FROM eclipse-temurin:21-jre
WORKDIR /app
COPY target/freehand-java.jar /app/freehand-java.jar
ENV FREEHAND_PORT=7788
ENV FREEHAND_HOST=0.0.0.0
EXPOSE 7788
ENTRYPOINT ["java", "-jar", "/app/freehand-java.jar"]
