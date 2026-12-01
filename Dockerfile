FROM eclipse-temurin:17-jdk-alpine
WORKDIR /app
COPY ECommerceSystem.java .
COPY web ./web
RUN javac ECommerceSystem.java
EXPOSE 8080
CMD ["java", "ECommerceSystem", "web"]
