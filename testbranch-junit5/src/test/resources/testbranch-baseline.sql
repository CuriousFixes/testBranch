CREATE TABLE isolated_record (
    id integer PRIMARY KEY,
    value text NOT NULL
);
INSERT INTO isolated_record(id, value) VALUES (1, 'baseline');
