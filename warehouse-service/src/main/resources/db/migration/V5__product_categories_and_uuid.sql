ALTER TABLE delivery_items
    DROP CONSTRAINT delivery_items_product_type_check,
    DROP CONSTRAINT delivery_items_product_id_check,
    ALTER COLUMN product_type TYPE VARCHAR(32);

ALTER TABLE delivery_items
    ADD CONSTRAINT delivery_items_product_type_check
        CHECK (product_type IN ('DRY_FOOD', 'FROZEN_FOOD', 'DRINKS_AND_ALCOHOL', 'NON_FOOD')),
    ADD CONSTRAINT delivery_items_product_id_check
        CHECK (product_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$');
