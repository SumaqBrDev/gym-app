#!/bin/sh
# First start of the data volume only (docker-entrypoint-initdb.d): the image bootstraps the `postgres` superuser,
# this creates the non-superuser migration owner the application expects (LOGIN, CREATEROLE) and hands it the
# database. The runtime role `gym_app` is created by migration V1; its password is set by the backend at start-up.
set -eu

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
    -v owner="$DB_OWNER_USER" -v owner_password="$DB_OWNER_PASSWORD" -v db="$POSTGRES_DB" <<'SQL'
create role :"owner" login createrole nosuperuser password :'owner_password';
alter database :"db" owner to :"owner";
SQL
