# Build backend
FROM maven:3.9-eclipse-temurin-17 AS backend
WORKDIR /build
COPY backend/pom.xml .
RUN mvn -q -B dependency:go-offline
COPY backend/src ./src
RUN mvn -q -B package -DskipTests
# Build frontend (Next.js + TypeScript, same as AI Copilot)
FROM node:22-bookworm-slim AS frontend
WORKDIR /app
COPY frontend/package.json ./
RUN npm install --no-audit --no-fund
COPY frontend/ ./
RUN npm run build
# Runtime: Next.js (public PORT) + Spring Boot (internal 8080)
FROM node:22-bookworm-slim
RUN apt-get update -qq && apt-get install -y -qq --no-install-recommends openjdk-17-jre-headless curl && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=backend /build/target/*.jar ./backend.jar
COPY --from=frontend /app/.next/standalone ./frontend
COPY --from=frontend /app/.next/static ./frontend/.next/static
COPY start.sh ./start.sh
RUN chmod +x start.sh && mkdir -p /app/data
ENV BACKEND_PORT=8080 BACKEND_URL=http://localhost:8080 NODE_ENV=production
EXPOSE 3000
CMD ["./start.sh"]
