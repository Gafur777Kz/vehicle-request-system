-- ещё сотрудники. Имена приходят одной строкой через запятую из настроек:
-- на ноутбуке из application-dev.yaml, на сервере из переменной CSS_EXTRA_EMPLOYEES
-- временный пароль тот же, что у employee; при первом входе каждый меняет его на свой
INSERT INTO users (username, password_hash, role, must_change_password)
SELECT trim(name), '${employeehash}', 'EMPLOYEE', true
FROM unnest(string_to_array('${extraemployees}', ',')) AS name
WHERE trim(name) <> '';
