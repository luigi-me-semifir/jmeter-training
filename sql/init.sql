-- ═══════════════════════════════════════════════════════════════
-- Script d'initialisation - Formation JMeter Avancé
-- Base de données : TrainingDB
--
-- ANTI-PATTERNS volontaires dans ce script :
--   • Pas d'index sur products.description (requis par l'AP1)
--   • Pas d'index sur orders.product_id / orders.customer_id (AP2)
-- ═══════════════════════════════════════════════════════════════

-- Création de la base
IF NOT EXISTS (SELECT name FROM sys.databases WHERE name = 'TrainingDB')
BEGIN
    CREATE DATABASE TrainingDB;
END;
GO

USE TrainingDB;
GO

-- ─────────────────────────────────────────────────────────────
-- TABLE : products
-- Index sur name et category, mais PAS sur description (volontaire)
-- ─────────────────────────────────────────────────────────────
IF OBJECT_ID('products', 'U') IS NOT NULL DROP TABLE products;

CREATE TABLE products (
    id              BIGINT IDENTITY(1,1) PRIMARY KEY,
    name            NVARCHAR(255)   NOT NULL,
    description     NVARCHAR(MAX),          -- ⚠️ PAS d'index ici
    price           DECIMAL(10,2)   NOT NULL,
    category        NVARCHAR(100)   NOT NULL,
    stock_quantity  INT             DEFAULT 0,
    created_at      DATETIME2       DEFAULT GETDATE()
);

-- Index corrects (sur name et category)
CREATE INDEX idx_product_name     ON products(name);
CREATE INDEX idx_product_category ON products(category);
-- ⚠️ Intentionnellement PAS d'index sur description
GO

-- ─────────────────────────────────────────────────────────────
-- TABLE : customers
-- ─────────────────────────────────────────────────────────────
IF OBJECT_ID('customers', 'U') IS NOT NULL DROP TABLE customers;

CREATE TABLE customers (
    id          BIGINT IDENTITY(1,1) PRIMARY KEY,
    username    NVARCHAR(100)   NOT NULL,
    email       NVARCHAR(255)   NOT NULL,
    full_name   NVARCHAR(200),
    address     NVARCHAR(500),
    created_at  DATETIME2       DEFAULT GETDATE()
);

CREATE UNIQUE INDEX idx_customer_email ON customers(email);
GO

-- ─────────────────────────────────────────────────────────────
-- TABLE : orders
-- Pas d'index sur product_id et customer_id (volontaire pour AP2)
-- ─────────────────────────────────────────────────────────────
IF OBJECT_ID('orders', 'U') IS NOT NULL DROP TABLE orders;

CREATE TABLE orders (
    id          BIGINT IDENTITY(1,1) PRIMARY KEY,
    product_id  BIGINT          NOT NULL,
    customer_id BIGINT          NOT NULL,
    quantity    INT             NOT NULL DEFAULT 1,
    total_price DECIMAL(12,2)  NOT NULL,
    status      NVARCHAR(50)   NOT NULL DEFAULT 'PENDING',
    created_at  DATETIME2      DEFAULT GETDATE()
);

-- Seulement un index sur status
CREATE INDEX idx_order_status ON orders(status);
-- ⚠️ Intentionnellement PAS d'index sur product_id ni customer_id
-- Les lookups individuels (N+1) feront des scans de table
GO

-- ═══════════════════════════════════════════════════════════════
-- GÉNÉRATION DES DONNÉES
-- ═══════════════════════════════════════════════════════════════

-- ─────────────────────────────────────────────────────────────
-- 50 000 produits avec descriptions longues (pour rendre le LIKE lent)
-- Utilise une CTE récursive + cross join pour la vitesse
-- ─────────────────────────────────────────────────────────────
PRINT 'Inserting 50,000 products...';

WITH nums AS (
    SELECT TOP 50000
        ROW_NUMBER() OVER (ORDER BY (SELECT NULL)) AS n
    FROM sys.all_objects a CROSS JOIN sys.all_objects b
)
INSERT INTO products (name, description, price, category, stock_quantity, created_at)
SELECT
    N'Product-' + CAST(n AS NVARCHAR(10)),

    -- Description longue pour que le LIKE soit coûteux
    N'This product number ' + CAST(n AS NVARCHAR(10)) +
    N' is an excellent item in its category. It features high-quality materials, ' +
    N'premium construction, and outstanding durability. Perfect for professional use. ' +
    N'Model reference: REF-' + CAST(n * 7 AS NVARCHAR(10)) +
    N'. Available in multiple configurations. ' +
    CASE n % 5
        WHEN 0 THEN N'Advanced electronics with microprocessor control and digital display. Energy efficient and certified.'
        WHEN 1 THEN N'Premium clothing item made from sustainable fabrics. Machine washable. Available in all sizes.'
        WHEN 2 THEN N'Food grade product, organic certified, no artificial additives. Best before 12 months.'
        WHEN 3 THEN N'Professional sports equipment for indoor and outdoor use. Ergonomic design for maximum performance.'
        ELSE        N'Educational book with comprehensive coverage of the subject matter. Includes exercises and solutions.'
    END,

    -- Prix aléatoire entre 5 et 1000
    CAST(5 + (ABS(CHECKSUM(NEWID())) % 995) + (ABS(CHECKSUM(NEWID())) % 100) / 100.0 AS DECIMAL(10,2)),

    -- Catégorie cyclique
    CASE n % 5
        WHEN 0 THEN N'Electronics'
        WHEN 1 THEN N'Clothing'
        WHEN 2 THEN N'Food'
        WHEN 3 THEN N'Sports'
        ELSE        N'Books'
    END,

    -- Stock
    ABS(CHECKSUM(NEWID())) % 1000,

    -- Date sur les 2 dernières années
    DATEADD(day, -(ABS(CHECKSUM(NEWID())) % 730), GETDATE())
FROM nums;

PRINT 'Products inserted: ' + CAST(@@ROWCOUNT AS VARCHAR);
GO

-- ─────────────────────────────────────────────────────────────
-- 5 000 clients
-- ─────────────────────────────────────────────────────────────
PRINT 'Inserting 5,000 customers...';

WITH nums AS (
    SELECT TOP 5000
        ROW_NUMBER() OVER (ORDER BY (SELECT NULL)) AS n
    FROM sys.all_objects a CROSS JOIN sys.all_objects b
)
INSERT INTO customers (username, email, full_name, address, created_at)
SELECT
    N'user' + CAST(n AS NVARCHAR(10)),
    N'user' + CAST(n AS NVARCHAR(10)) + N'@training-demo.com',
    CASE n % 10
        WHEN 0 THEN N'Alice Martin'
        WHEN 1 THEN N'Bob Dupont'
        WHEN 2 THEN N'Claire Bernard'
        WHEN 3 THEN N'David Leroy'
        WHEN 4 THEN N'Emma Moreau'
        WHEN 5 THEN N'François Simon'
        WHEN 6 THEN N'Géraldine Laurent'
        WHEN 7 THEN N'Henri Lefebvre'
        WHEN 8 THEN N'Isabelle Roux'
        ELSE N'Jacques Fournier'
    END + N' #' + CAST(n AS NVARCHAR(10)),
    N'Rue ' + CAST(n AS NVARCHAR(10)) + N', ' +
    CASE n % 5
        WHEN 0 THEN N'75001 Paris'
        WHEN 1 THEN N'69001 Lyon'
        WHEN 2 THEN N'13001 Marseille'
        WHEN 3 THEN N'59000 Lille'
        ELSE        N'33000 Bordeaux'
    END,
    DATEADD(day, -(ABS(CHECKSUM(NEWID())) % 365), GETDATE())
FROM nums;

PRINT 'Customers inserted: ' + CAST(@@ROWCOUNT AS VARCHAR);
GO

-- ─────────────────────────────────────────────────────────────
-- 200 000 commandes (table principale des N+1)
-- ─────────────────────────────────────────────────────────────
PRINT 'Inserting 200,000 orders (this may take a moment)...';

DECLARE @batch      INT    = 0;
DECLARE @batchSize  INT    = 10000;
DECLARE @total      INT    = 200000;
DECLARE @maxProd    BIGINT = 50000;
DECLARE @maxCust    BIGINT = 5000;
DECLARE @inserted   INT    = 0;

WHILE @batch * @batchSize < @total
BEGIN
    INSERT INTO orders (product_id, customer_id, quantity, total_price, status, created_at)
    SELECT TOP (@batchSize)
        1 + (ABS(CHECKSUM(NEWID())) % @maxProd),
        1 + (ABS(CHECKSUM(NEWID())) % @maxCust),
        1 + (ABS(CHECKSUM(NEWID())) % 10),
        CAST(10 + (ABS(CHECKSUM(NEWID())) % 990) AS DECIMAL(12,2)),
        CASE ABS(CHECKSUM(NEWID())) % 5
            WHEN 0 THEN N'PENDING'
            WHEN 1 THEN N'CONFIRMED'
            WHEN 2 THEN N'SHIPPED'
            WHEN 3 THEN N'DELIVERED'
            ELSE        N'CANCELLED'
        END,
        DATEADD(day, -(ABS(CHECKSUM(NEWID())) % 365), GETDATE())
    FROM sys.all_objects a CROSS JOIN sys.all_objects b;

    SET @batch    = @batch + 1;
    SET @inserted = @inserted + @batchSize;
    PRINT 'Orders batch ' + CAST(@batch AS VARCHAR) + '/' + CAST(@total / @batchSize AS VARCHAR) + ' done (' + CAST(@inserted AS VARCHAR) + ' rows)';
END;

DECLARE @orderCount INT;
SELECT @orderCount = COUNT(*) FROM orders;
PRINT 'Orders inserted: ' + CAST(@orderCount AS VARCHAR);
GO

-- ─────────────────────────────────────────────────────────────
-- Vérification finale
-- ─────────────────────────────────────────────────────────────
SELECT
    'products'  AS [Table], COUNT(*) AS [Rows] FROM products
UNION ALL SELECT
    'customers' AS [Table], COUNT(*) AS [Rows] FROM customers
UNION ALL SELECT
    'orders'    AS [Table], COUNT(*) AS [Rows] FROM orders;

-- Affiche les index existants (pour valider que description n'est PAS indexé)
SELECT
    t.name AS table_name,
    i.name AS index_name,
    c.name AS column_name
FROM sys.indexes i
JOIN sys.index_columns ic ON i.object_id = ic.object_id AND i.index_id = ic.index_id
JOIN sys.columns c ON ic.object_id = c.object_id AND ic.column_id = c.column_id
JOIN sys.tables t ON i.object_id = t.object_id
WHERE t.name IN ('products', 'orders', 'customers')
  AND i.type > 0
ORDER BY t.name, i.name;

PRINT 'Database initialization complete!';
GO
