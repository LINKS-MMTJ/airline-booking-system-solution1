-- =====================================================================
-- 在线机票预订系统 · 航空公司数据库模式（MySQL 8.x 参考脚本）
-- 题目说明：不同航空公司可能使用 Oracle 或 MySQL，但共享同一数据模型。
-- 本实验的实际运行版本使用 H2（schema-h2.sql）；本脚本展示同一模型在
-- MySQL 上的等价 DDL，供报告与迁移参考。每个航空公司使用独立 database/account。
-- =====================================================================

CREATE DATABASE IF NOT EXISTS airline_sb CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
-- 另两家：CREATE DATABASE IF NOT EXISTS airline_ec ...; airline_sr ...
-- USE airline_sb;

CREATE TABLE IF NOT EXISTS airline (
    code VARCHAR(4) PRIMARY KEY,
    name VARCHAR(80) NOT NULL,
    own_discount DECIMAL(5,2) NOT NULL,
    CONSTRAINT chk_airline_discount CHECK (own_discount >= 0 AND own_discount <= 100)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS airport (
    code VARCHAR(4) PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    city VARCHAR(60) NOT NULL,
    country VARCHAR(60) NOT NULL,
    connection_time_min INT NOT NULL,
    CONSTRAINT chk_airport_connection CHECK (connection_time_min >= 0)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS airplane (
    id VARCHAR(16) PRIMARY KEY,
    airline_code VARCHAR(4) NOT NULL,
    name VARCHAR(60) NOT NULL,
    type VARCHAR(40) NOT NULL,
    seat_rows INT NOT NULL,
    CONSTRAINT fk_airplane_airline FOREIGN KEY (airline_code) REFERENCES airline(code),
    CONSTRAINT chk_airplane_rows CHECK (seat_rows > 0)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS flight (
    airline_code VARCHAR(4) NOT NULL,
    flight_number VARCHAR(8) NOT NULL,
    origin_code VARCHAR(4) NOT NULL,
    destination_code VARCHAR(4) NOT NULL,
    departure_time TIME NOT NULL,
    arrival_time TIME NOT NULL,
    fare DECIMAL(10,2) NOT NULL,
    airplane_id VARCHAR(16) NOT NULL,
    PRIMARY KEY (airline_code, flight_number),
    CONSTRAINT fk_flight_airline FOREIGN KEY (airline_code) REFERENCES airline(code),
    CONSTRAINT fk_flight_origin FOREIGN KEY (origin_code) REFERENCES airport(code),
    CONSTRAINT fk_flight_destination FOREIGN KEY (destination_code) REFERENCES airport(code),
    CONSTRAINT fk_flight_airplane FOREIGN KEY (airplane_id) REFERENCES airplane(id),
    CONSTRAINT chk_flight_fare CHECK (fare > 0),
    CONSTRAINT chk_flight_route CHECK (origin_code <> destination_code),
    INDEX idx_flight_route (origin_code, destination_code)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS flight_instance (
    id VARCHAR(40) PRIMARY KEY,
    airline_code VARCHAR(4) NOT NULL,
    flight_number VARCHAR(8) NOT NULL,
    flight_date DATE NOT NULL,
    status VARCHAR(12) NOT NULL DEFAULT 'SCHEDULED',
    CONSTRAINT fk_instance_flight FOREIGN KEY (airline_code, flight_number)
        REFERENCES flight(airline_code, flight_number),
    CONSTRAINT uq_instance UNIQUE (airline_code, flight_number, flight_date),
    INDEX idx_instance_date (flight_date)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS reservation (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    booking_ref VARCHAR(24) NOT NULL,
    airline_code VARCHAR(4) NOT NULL,
    instance_id VARCHAR(40) NOT NULL,
    seat_preference VARCHAR(8) NOT NULL,
    status VARCHAR(12) NOT NULL DEFAULT 'CONFIRMED',
    created_at DATETIME(3) NOT NULL,
    cancelled_at DATETIME(3) NULL,
    CONSTRAINT fk_reservation_airline FOREIGN KEY (airline_code) REFERENCES airline(code),
    CONSTRAINT fk_reservation_instance FOREIGN KEY (instance_id) REFERENCES flight_instance(id),
    CONSTRAINT uq_reservation_booking_instance UNIQUE (booking_ref, instance_id),
    CONSTRAINT chk_reservation_status CHECK (status IN ('CONFIRMED', 'CANCELLED')),
    INDEX idx_reservation_ref (booking_ref)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS flight_seat (
    instance_id VARCHAR(40) NOT NULL,
    row_no INT NOT NULL,
    seat_letter VARCHAR(2) NOT NULL,
    seat_type VARCHAR(8) NOT NULL,
    is_empty BOOLEAN NOT NULL DEFAULT TRUE,
    reservation_id BIGINT NULL,
    PRIMARY KEY (instance_id, row_no, seat_letter),
    CONSTRAINT fk_seat_instance FOREIGN KEY (instance_id) REFERENCES flight_instance(id),
    CONSTRAINT fk_seat_reservation FOREIGN KEY (reservation_id) REFERENCES reservation(id),
    CONSTRAINT chk_seat_type CHECK (seat_type IN ('WINDOW', 'AISLE', 'MIDDLE')),
    INDEX idx_flight_seat_empty (instance_id, is_empty, seat_type)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS booking_passenger (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    reservation_id BIGINT NOT NULL,
    passenger_name VARCHAR(80) NOT NULL,
    passport_no VARCHAR(24) NOT NULL,
    row_no INT NOT NULL,
    seat_letter VARCHAR(2) NOT NULL,
    seat_type VARCHAR(8) NOT NULL,
    CONSTRAINT fk_passenger_reservation FOREIGN KEY (reservation_id) REFERENCES reservation(id),
    CONSTRAINT uq_passenger_passport UNIQUE (reservation_id, passport_no)
) ENGINE=InnoDB;
