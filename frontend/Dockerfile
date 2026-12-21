FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY index.html app.js style.css /usr/share/nginx/html/
# keycloak-js 25.0.6 (Apache-2.0) et Chart.js 4.4.1 (MIT), servis localement : aucun CDN
COPY vendor /usr/share/nginx/html/vendor
EXPOSE 80
