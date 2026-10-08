CREATE TABLE service_client_token_types (
    service_client_id CHAR(36)    NOT NULL,
    token_type        VARCHAR(32) NOT NULL,
    PRIMARY KEY (service_client_id, token_type),
    CONSTRAINT fk_token_types_client FOREIGN KEY (service_client_id) REFERENCES service_clients(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
