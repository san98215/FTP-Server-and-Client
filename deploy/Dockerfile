# Build stage
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY FTP-Server/src/myftpserver.java .
RUN javac myftpserver.java

# Runtime stage
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /src/myftpserver.class .

VOLUME ["/data"]
EXPOSE 2121 2122

ENV NPORT=2121
ENV TPORT=2122

CMD ["sh", "-c", "cd /data && java -cp /app myftpserver $NPORT $TPORT"]
