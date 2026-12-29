LOCK TABLE store_scopes IN SHARE ROW EXCLUSIVE MODE;

DO $$
BEGIN
    IF (SELECT array_agg(store_id::text ORDER BY store_id) FROM store_scopes)
            IS DISTINCT FROM ARRAY['S-1', 'S-2'] THEN
        RAISE EXCEPTION 'Проверьте store_scopes перед миграцией. Ожидаются только S-1 и S-2.';
    END IF;
END;
$$;

ALTER TABLE store_scopes ADD COLUMN display_name VARCHAR(100);
UPDATE store_scopes SET display_name = 'Москва' WHERE store_id = 'S-1';
UPDATE store_scopes SET display_name = 'Санкт-Петербург' WHERE store_id = 'S-2';
ALTER TABLE store_scopes ALTER COLUMN display_name SET NOT NULL;

-- Справочник задан миграциями. Попытка изменить его состав или названия отменяет команду целиком.
CREATE FUNCTION protect_store_directory() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Список магазинов STORE фиксирован' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER fixed_store_directory
    BEFORE INSERT OR UPDATE OR DELETE OR TRUNCATE ON store_scopes
    FOR EACH STATEMENT EXECUTE FUNCTION protect_store_directory();
