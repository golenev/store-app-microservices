LOCK TABLE stores IN SHARE ROW EXCLUSIVE MODE;

DO $$
BEGIN
    IF (SELECT array_agg(store_id || '=' || city ORDER BY store_id) FROM stores)
            IS DISTINCT FROM ARRAY['S-1=MOSCOW', 'S-2=SPB'] THEN
        RAISE EXCEPTION 'Проверьте stores перед миграцией. Ожидаются только S-1 (MOSCOW) и S-2 (SPB).';
    END IF;
END;
$$;

-- Сохраняет привязку магазинов к городам. Приёмка по-прежнему может увеличивать delivery_sequence.
CREATE FUNCTION protect_store_directory() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Список магазинов WAREHOUSE фиксирован' USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER fixed_store_directory
    BEFORE INSERT OR UPDATE OF store_id, city OR DELETE OR TRUNCATE ON stores
    FOR EACH STATEMENT EXECUTE FUNCTION protect_store_directory();
