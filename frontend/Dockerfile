# =========================================================================
# Stage 1: Build Stage (Node.js builds minified static React SPA)
# =========================================================================
FROM node:20-alpine AS builder

WORKDIR /app

# Cache package dependencies layer
COPY package.json package-lock.json* ./
RUN npm ci || npm install

# Copy source and produce production bundle in /app/dist
COPY . .
RUN npm run build

# =========================================================================
# Stage 2: Web Server Stage (Nginx Alpine serves HTML/CSS/JS)
# =========================================================================
FROM nginx:1.27-alpine AS runtime

# Remove default Nginx welcome site
RUN rm -rf /usr/share/nginx/html/*

# Copy compiled static assets from builder stage
COPY --from=builder /app/dist /usr/share/nginx/html

# Copy production Nginx reverse proxy configuration
COPY nginx.conf /etc/nginx/conf.d/default.conf

# Expose HTTP port
EXPOSE 80

# Run Nginx in foreground
CMD ["nginx", "-g", "daemon off;"]
