-- временный пароль: пока флаг true, логин не выдаёт токен и просит сменить пароль
-- V1 и V2 не меняем, новое изменение схемы - новая миграция
ALTER TABLE users ADD COLUMN must_change_password boolean NOT NULL DEFAULT true;
