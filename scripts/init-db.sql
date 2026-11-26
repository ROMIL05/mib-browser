-- PostgreSQL Initialization Script for SNMP MIB Browser
-- Run as superuser (e.g., sudo -u postgres psql -f scripts/init-db.sql)

DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'mibrowser') THEN
        CREATE USER mibrowser WITH PASSWORD 'postgres';
    END IF;
END
$$;

SELECT 'CREATE DATABASE mibrowser OWNER mibrowser'
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'mibrowser')\gexec

GRANT ALL PRIVILEGES ON DATABASE mibrowser TO mibrowser;
