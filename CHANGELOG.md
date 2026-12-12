# Changelog

## Rating 2
- REST: POST, GET, 201, 400, 404, 409
- Security: login, two roles (EMPLOYEE, MANAGER), 401, 403
- Frontend: our page on the server, in this process, https://vehicle-request-system.onrender.com/
- Config: dev and prod, health and info
- Integration: timeout, correlation id, one log line
- Delivery: Dockerfile, CI verify, CD to the server, public health 200
- Frozen: bug fixes only until the defense

## After the freeze (asked by the teacher)
- Database moved from Render to Neon (PostgreSQL 16, Frankfurt), created 12.12.2026
- Temporary password: Flyway V3, login gives 403 PASSWORD_CHANGE_REQUIRED, POST /api/v1/auth/change-password writes a new BCrypt hash
- Flyway V4: five more employees, names from CSS_EXTRA_EMPLOYEES, temporary password on first login
- New page design: approve button only for MANAGER, server response panel at the bottom right
