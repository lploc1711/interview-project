-- Create isolated schemas per microservice within the shared local Postgres instance
CREATE SCHEMA IF NOT EXISTS orders;
CREATE SCHEMA IF NOT EXISTS fulfillment;
