-- пользователи для входа. Пароль хранится только BCrypt-хешем
-- имена и хеши в этом файле не записаны: Flyway подставляет их из настроек
-- dev: application-dev.yaml, prod: переменные окружения CSS_EMPLOYEE_* и CSS_MANAGER_*
CREATE TABLE users (
  username       text PRIMARY KEY,
  password_hash  text NOT NULL,
  role           text NOT NULL,
  CONSTRAINT users_role_known CHECK (role IN ('EMPLOYEE', 'MANAGER'))
);

INSERT INTO users (username, password_hash, role) VALUES
  ('${employeelogin}', '${employeehash}', 'EMPLOYEE'),
  ('${managerlogin}', '${managerhash}', 'MANAGER');
