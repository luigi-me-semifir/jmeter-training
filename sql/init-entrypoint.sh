#!/bin/bash
# Script d'initialisation SQL Server
# Attend que SQL Server soit prêt, puis exécute init.sql

SA_PASSWORD="${SA_PASSWORD:-Training@2024!}"
SQLSERVER_HOST="${SQLSERVER_HOST:-sqlserver}"
MAX_RETRIES=30
RETRY_DELAY=5

echo "=== SQL Server Initializer ==="
echo "Waiting for SQL Server at ${SQLSERVER_HOST}:1433 to be ready..."

# Attendre que SQL Server accepte les connexions
RETRY_COUNT=0
until /opt/mssql-tools18/bin/sqlcmd \
    -S "${SQLSERVER_HOST},1433" \
    -U sa \
    -P "${SA_PASSWORD}" \
    -Q "SELECT 1" \
    -No \
    -l 5 \
    > /dev/null 2>&1; do

    RETRY_COUNT=$((RETRY_COUNT + 1))
    if [ $RETRY_COUNT -ge $MAX_RETRIES ]; then
        echo "ERROR: SQL Server not ready after ${MAX_RETRIES} attempts. Exiting."
        exit 1
    fi

    echo "SQL Server not ready yet (attempt ${RETRY_COUNT}/${MAX_RETRIES}). Waiting ${RETRY_DELAY}s..."
    sleep $RETRY_DELAY
done

echo "SQL Server is ready! Running initialization script..."

# Exécuter le script d'initialisation
/opt/mssql-tools18/bin/sqlcmd \
    -S "${SQLSERVER_HOST},1433" \
    -U sa \
    -P "${SA_PASSWORD}" \
    -i /init.sql \
    -No \
    -e

EXIT_CODE=$?

if [ $EXIT_CODE -eq 0 ]; then
    echo "=== Database initialization completed successfully ==="
else
    echo "=== ERROR: Database initialization failed with code ${EXIT_CODE} ==="
    exit $EXIT_CODE
fi
