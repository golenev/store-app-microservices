ALTER TABLE inventory
    DROP CONSTRAINT inventory_product_type_check,
    DROP CONSTRAINT inventory_product_id_check,
    ALTER COLUMN product_type TYPE VARCHAR(32);

ALTER TABLE inventory
    ADD CONSTRAINT inventory_product_type_check
        CHECK (product_type IN ('DRY_FOOD', 'FROZEN_FOOD', 'DRINKS_AND_ALCOHOL', 'NON_FOOD')),
    ADD CONSTRAINT inventory_product_id_check
        CHECK (product_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$');
