-- V2__create_commerce_core.sql
-- Consolidated commerce schema: catalog, price tiers, inventory, customers, carts, and orders.

-- 1. Catalog: categories, products, variants, attributes, and multi-tier pricing
CREATE TABLE categories (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id),
    name VARCHAR(150) NOT NULL,
    slug VARCHAR(150) NOT NULL,
    parent_id UUID,
    display_order INTEGER NOT NULL,
    CONSTRAINT uk_categories_tenant_slug UNIQUE (tenant_id, slug),
    CONSTRAINT uk_categories_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT fk_categories_tenant_parent FOREIGN KEY (tenant_id, parent_id)
        REFERENCES categories (tenant_id, id)
);

CREATE INDEX idx_categories_tenant_id ON categories (tenant_id);

CREATE TABLE products (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id),
    sku VARCHAR(100) NOT NULL,
    name VARCHAR(200) NOT NULL,
    slug VARCHAR(220),
    description VARCHAR(5000),
    base_price NUMERIC(19, 2) NOT NULL,
    compare_at_price NUMERIC(19, 2),
    status VARCHAR(16) NOT NULL,
    featured BOOLEAN NOT NULL DEFAULT FALSE,
    featured_order INTEGER,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_products_tenant_sku UNIQUE (tenant_id, sku),
    CONSTRAINT uk_products_tenant_slug UNIQUE (tenant_id, slug),
    CONSTRAINT uk_products_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT ck_products_base_price CHECK (base_price >= 0)
);

CREATE INDEX idx_products_tenant_id ON products (tenant_id);
CREATE INDEX idx_products_tenant_featured ON products (tenant_id, status, featured);
CREATE INDEX idx_products_tenant_price ON products (tenant_id, status, base_price);

CREATE TABLE product_variants (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id),
    product_id UUID NOT NULL,
    sku VARCHAR(100) NOT NULL,
    name VARCHAR(150) NOT NULL,
    price_adjustment NUMERIC(19, 2) NOT NULL,
    status VARCHAR(16) NOT NULL,
    CONSTRAINT uk_product_variants_tenant_sku UNIQUE (tenant_id, sku),
    CONSTRAINT uk_product_variants_tenant_product_id UNIQUE (tenant_id, product_id, id),
    CONSTRAINT fk_product_variants_tenant_product FOREIGN KEY (tenant_id, product_id)
        REFERENCES products (tenant_id, id) ON DELETE CASCADE
);

CREATE INDEX idx_product_variants_tenant_id ON product_variants (tenant_id);

CREATE TABLE product_categories (
    product_id UUID NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    category_id UUID NOT NULL REFERENCES categories (id) ON DELETE CASCADE,
    PRIMARY KEY (product_id, category_id)
);

CREATE TABLE variant_attributes (
    variant_id UUID NOT NULL REFERENCES product_variants (id) ON DELETE CASCADE,
    attribute_name VARCHAR(100) NOT NULL,
    attribute_value VARCHAR(255) NOT NULL,
    PRIMARY KEY (variant_id, attribute_name)
);

CREATE TABLE product_price_tiers (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL,
    product_id UUID NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    tier_code VARCHAR(50) NOT NULL,
    label VARCHAR(120) NOT NULL,
    min_quantity INTEGER NOT NULL CHECK (min_quantity >= 1),
    unit_price NUMERIC(19, 2),
    discount_percent NUMERIC(5, 2),
    CONSTRAINT uk_product_price_tiers_code UNIQUE (product_id, tier_code),
    CONSTRAINT chk_price_tier_value CHECK (
        (unit_price IS NOT NULL AND unit_price >= 0)
        OR (discount_percent IS NOT NULL AND discount_percent > 0 AND discount_percent <= 100)
    )
);

CREATE INDEX idx_product_price_tiers_product
    ON product_price_tiers (tenant_id, product_id, min_quantity);

SELECT enforce_tenant_row_level_security('products');
SELECT enforce_tenant_row_level_security('categories');
SELECT enforce_tenant_row_level_security('product_variants');
SELECT enforce_tenant_row_level_security('product_price_tiers');

ALTER TABLE product_categories ENABLE ROW LEVEL SECURITY;
ALTER TABLE product_categories FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON product_categories FOR ALL
    USING (EXISTS (
        SELECT 1 FROM products p JOIN categories c ON c.id = category_id
        WHERE p.id = product_id AND p.tenant_id = c.tenant_id
            AND p.tenant_id = NULLIF(current_setting('app.current_tenant', true), '')
    ))
    WITH CHECK (EXISTS (
        SELECT 1 FROM products p JOIN categories c ON c.id = category_id
        WHERE p.id = product_id AND p.tenant_id = c.tenant_id
            AND p.tenant_id = NULLIF(current_setting('app.current_tenant', true), '')
    ));

ALTER TABLE variant_attributes ENABLE ROW LEVEL SECURITY;
ALTER TABLE variant_attributes FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON variant_attributes FOR ALL
    USING (EXISTS (
        SELECT 1 FROM product_variants v
        WHERE v.id = variant_id
            AND v.tenant_id = NULLIF(current_setting('app.current_tenant', true), '')
    ))
    WITH CHECK (EXISTS (
        SELECT 1 FROM product_variants v
        WHERE v.id = variant_id
            AND v.tenant_id = NULLIF(current_setting('app.current_tenant', true), '')
    ));

-- 2. Inventory: stock levels, movements, and reservations
CREATE TABLE stock_levels (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id),
    product_id UUID NOT NULL,
    variant_id UUID,
    total_quantity INTEGER NOT NULL DEFAULT 0,
    available_quantity INTEGER NOT NULL DEFAULT 0,
    reserved_quantity INTEGER NOT NULL DEFAULT 0,
    reorder_level INTEGER NOT NULL DEFAULT 0,
    reorder_quantity INTEGER NOT NULL DEFAULT 0,
    last_updated TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_stock_levels_product FOREIGN KEY (tenant_id, product_id)
        REFERENCES products (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT fk_stock_levels_variant FOREIGN KEY (tenant_id, product_id, variant_id)
        REFERENCES product_variants (tenant_id, product_id, id) ON DELETE CASCADE,
    CONSTRAINT ck_stock_levels_quantities CHECK (
        total_quantity >= 0 AND available_quantity >= 0 AND reserved_quantity >= 0
        AND available_quantity + reserved_quantity = total_quantity
        AND reorder_level >= 0 AND reorder_quantity >= 0)
);

CREATE INDEX idx_stock_levels_tenant_id ON stock_levels (tenant_id);
CREATE UNIQUE INDEX uk_stock_levels_tenant_product_variant
    ON stock_levels (tenant_id, product_id, variant_id) NULLS NOT DISTINCT;

CREATE TABLE inventory_movements (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id),
    product_id UUID NOT NULL,
    variant_id UUID,
    type VARCHAR(16) NOT NULL,
    quantity INTEGER NOT NULL,
    previous_total INTEGER NOT NULL,
    new_total INTEGER NOT NULL,
    reference_id VARCHAR(100),
    notes VARCHAR(1000),
    timestamp TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_inventory_movements_product FOREIGN KEY (tenant_id, product_id)
        REFERENCES products (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT fk_inventory_movements_variant FOREIGN KEY (tenant_id, product_id, variant_id)
        REFERENCES product_variants (tenant_id, product_id, id) ON DELETE CASCADE,
    CONSTRAINT ck_inventory_movements_quantity CHECK (quantity > 0)
);

CREATE INDEX idx_inventory_movements_tenant_id ON inventory_movements (tenant_id);
CREATE INDEX idx_inventory_movements_tenant_product ON inventory_movements (tenant_id, product_id);

CREATE TABLE stock_reservations (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id),
    product_id UUID NOT NULL,
    variant_id UUID,
    quantity INTEGER NOT NULL,
    reference_id VARCHAR(100) NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT fk_stock_reservations_product FOREIGN KEY (tenant_id, product_id)
        REFERENCES products (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT fk_stock_reservations_variant FOREIGN KEY (tenant_id, product_id, variant_id)
        REFERENCES product_variants (tenant_id, product_id, id) ON DELETE CASCADE,
    CONSTRAINT ck_stock_reservations_quantity CHECK (quantity > 0)
);

CREATE INDEX idx_stock_reservations_tenant_id ON stock_reservations (tenant_id);
CREATE INDEX idx_stock_reservations_tenant_reference ON stock_reservations (tenant_id, reference_id);
CREATE INDEX idx_stock_reservations_active_expiry
    ON stock_reservations (tenant_id, expires_at)
    WHERE status = 'ACTIVE' AND expires_at IS NOT NULL;

SELECT enforce_tenant_row_level_security('stock_levels');
SELECT enforce_tenant_row_level_security('inventory_movements');
SELECT enforce_tenant_row_level_security('stock_reservations');

-- 3. Customers (tenant-scoped directory independent of Keycloak accounts)
CREATE TABLE customers (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id),
    user_id UUID,
    full_name VARCHAR(200) NOT NULL,
    email VARCHAR(255),
    phone VARCHAR(50),
    notes VARCHAR(1000),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    deleted_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uk_customers_tenant_id UNIQUE (tenant_id, id)
);

CREATE INDEX idx_customers_tenant_id ON customers (tenant_id);
CREATE INDEX idx_customers_tenant_full_name ON customers (tenant_id, lower(full_name));
CREATE INDEX idx_customers_tenant_deleted ON customers (tenant_id, deleted_at);

CREATE UNIQUE INDEX uk_customers_tenant_email
    ON customers (tenant_id, lower(email))
    WHERE email IS NOT NULL;

CREATE UNIQUE INDEX uk_customers_tenant_phone
    ON customers (tenant_id, phone)
    WHERE phone IS NOT NULL;

CREATE UNIQUE INDEX uk_customers_tenant_user
    ON customers (tenant_id, user_id)
    WHERE user_id IS NOT NULL;

SELECT enforce_tenant_row_level_security('customers');

-- 4. Carts & cart items (customer and guest storefront sessions)
CREATE TABLE carts (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id),
    customer_id UUID,
    owner_type VARCHAR(16) NOT NULL DEFAULT 'CUSTOMER',
    guest_session_hash VARCHAR(64),
    status VARCHAR(16) NOT NULL,
    order_id UUID,
    order_public_token VARCHAR(64),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    checked_out_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uk_carts_tenant_id UNIQUE (tenant_id, id)
);

CREATE UNIQUE INDEX uk_carts_active_customer
    ON carts (tenant_id, customer_id)
    WHERE status = 'ACTIVE';

CREATE UNIQUE INDEX uk_carts_active_guest
    ON carts (tenant_id, guest_session_hash)
    WHERE status = 'ACTIVE' AND owner_type = 'GUEST';

CREATE INDEX idx_carts_tenant_id ON carts (tenant_id);
CREATE INDEX idx_carts_tenant_customer ON carts (tenant_id, customer_id);

CREATE TABLE cart_items (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id),
    cart_id UUID NOT NULL,
    product_id UUID NOT NULL,
    variant_id UUID,
    quantity INTEGER NOT NULL,
    unit_price NUMERIC(19, 2) NOT NULL,
    line_total NUMERIC(19, 2) NOT NULL,
    CONSTRAINT fk_cart_items_cart FOREIGN KEY (tenant_id, cart_id)
        REFERENCES carts (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT fk_cart_items_product FOREIGN KEY (tenant_id, product_id)
        REFERENCES products (tenant_id, id),
    CONSTRAINT fk_cart_items_variant FOREIGN KEY (tenant_id, product_id, variant_id)
        REFERENCES product_variants (tenant_id, product_id, id),
    CONSTRAINT ck_cart_items_amounts CHECK (quantity > 0 AND unit_price >= 0 AND line_total >= 0),
    CONSTRAINT ck_cart_items_line_total CHECK (line_total = quantity * unit_price)
);

CREATE INDEX idx_cart_items_tenant_id ON cart_items (tenant_id);
CREATE INDEX idx_cart_items_cart ON cart_items (cart_id);
CREATE UNIQUE INDEX uk_cart_items_cart_product_variant
    ON cart_items (cart_id, product_id, variant_id) NULLS NOT DISTINCT;

SELECT enforce_tenant_row_level_security('carts');
SELECT enforce_tenant_row_level_security('cart_items');

-- 5. Orders & order lines
CREATE TABLE orders (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id),
    customer_id UUID,
    cart_id UUID,
    public_token VARCHAR(64),
    status VARCHAR(16) NOT NULL,
    subtotal NUMERIC(19, 2) NOT NULL,
    total NUMERIC(19, 2) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    confirmed_at TIMESTAMP WITH TIME ZONE,
    completed_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uk_orders_tenant_id UNIQUE (tenant_id, id),
    CONSTRAINT ck_orders_amounts CHECK (subtotal >= 0 AND total >= 0)
);

CREATE INDEX idx_orders_tenant_id ON orders (tenant_id);
CREATE INDEX idx_orders_tenant_customer ON orders (tenant_id, customer_id);
CREATE INDEX idx_orders_tenant_status_created ON orders (tenant_id, status, created_at);

CREATE UNIQUE INDEX uk_orders_tenant_cart
    ON orders (tenant_id, cart_id)
    WHERE cart_id IS NOT NULL;

CREATE UNIQUE INDEX uk_orders_tenant_public_token
    ON orders (tenant_id, public_token)
    WHERE public_token IS NOT NULL;

CREATE TABLE order_lines (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id),
    order_id UUID NOT NULL,
    product_id UUID NOT NULL,
    variant_id UUID,
    product_name VARCHAR(255),
    sku VARCHAR(120),
    variant_name VARCHAR(255),
    quantity INTEGER NOT NULL,
    unit_price NUMERIC(19, 2) NOT NULL,
    line_total NUMERIC(19, 2) NOT NULL,
    CONSTRAINT fk_order_lines_order FOREIGN KEY (tenant_id, order_id)
        REFERENCES orders (tenant_id, id) ON DELETE CASCADE,
    CONSTRAINT fk_order_lines_product FOREIGN KEY (tenant_id, product_id)
        REFERENCES products (tenant_id, id),
    CONSTRAINT fk_order_lines_variant FOREIGN KEY (tenant_id, product_id, variant_id)
        REFERENCES product_variants (tenant_id, product_id, id),
    CONSTRAINT ck_order_lines_amounts CHECK (quantity > 0 AND unit_price >= 0 AND line_total >= 0),
    CONSTRAINT ck_order_lines_line_total CHECK (line_total = quantity * unit_price)
);

CREATE INDEX idx_order_lines_tenant_id ON order_lines (tenant_id);
CREATE INDEX idx_order_lines_tenant_order ON order_lines (tenant_id, order_id);

SELECT enforce_tenant_row_level_security('orders');
SELECT enforce_tenant_row_level_security('order_lines');
