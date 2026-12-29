-- A caller can qualify the table name without adding its schema to search_path.
ALTER FUNCTION guard_current_version()
    SET search_path TO pg_catalog, "${flyway:defaultSchema}", pg_temp;
ALTER FUNCTION guard_publication()
    SET search_path TO pg_catalog, "${flyway:defaultSchema}", pg_temp;
