FROM eclipse-temurin:8-jdk-alpine
WORKDIR /app

COPY . .

RUN mkdir -p out data && \
    if [ -d src ]; then \
      find src -name "*.java" > sources.txt && \
      javac -encoding UTF-8 -cp lib/h2-2.1.214.jar -d out @sources.txt && \
      rm -f sources.txt; \
    fi

EXPOSE 8080
CMD ["sh", "-c", "java -Dfile.encoding=UTF-8 -cp out:gymassistant.jar:lib/h2-2.1.214.jar com.gymassistant.Main ${PORT:-8080}"]
