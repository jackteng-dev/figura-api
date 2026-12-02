#!/usr/bin/env bash
# Commerce V3 P12: temporarily publish archived test fixtures in the ISOLATED test database for a local load run,
# then restore them. Refuses anything except the local figura-prodtest MySQL container and figura_shop_demo.
#   scripts/perf/perf-fixture.sh publish 240   # records ids in work/perf-fixture-ids.txt
#   scripts/perf/perf-fixture.sh restore       # sets exactly those ids back to ARCHIVED
set -euo pipefail
CONTAINER=figura-prodtest-mysql-1; DB=figura_shop_demo; IDS=work/perf-fixture-ids.txt
docker ps --format '{{.Names}}' | grep -qx "$CONTAINER" || { echo "isolated test container $CONTAINER not running" >&2; exit 2; }
sql(){ docker exec -i "$CONTAINER" sh -c "mysql -u\"\$MYSQL_USER\" -p\"\$MYSQL_PASSWORD\" -N $DB" 2>/dev/null; }
case "${1:-}" in
  publish)
    n=${2:-240}; [ -s "$IDS" ] && { echo "$IDS exists; run restore first" >&2; exit 2; }
    # Only archived products that still have an enabled SKU with inventory and valid masters.
    echo "SELECT p.id FROM catalog_product p WHERE p.status='ARCHIVED' AND EXISTS(SELECT 1 FROM catalog_sku s JOIN sku_inventory i ON i.sku_id=s.id WHERE s.product_id=p.id AND s.enabled=TRUE AND i.quantity>i.reserved) ORDER BY p.created_at DESC LIMIT $n;" | sql > "$IDS"
    [ -s "$IDS" ] || { echo "no candidate fixtures" >&2; exit 2; }
    list=$(sed "s/.*/'&'/" "$IDS" | paste -sd,)
    echo "UPDATE catalog_product SET status='PUBLISHED' WHERE status='ARCHIVED' AND id IN ($list);" | sql
    echo "published $(wc -l < "$IDS") fixtures";;
  restore)
    [ -s "$IDS" ] || { echo "nothing to restore" >&2; exit 0; }
    list=$(sed "s/.*/'&'/" "$IDS" | paste -sd,)
    echo "UPDATE catalog_product SET status='ARCHIVED' WHERE id IN ($list);" | sql
    echo "restored $(wc -l < "$IDS") fixtures"; rm -f "$IDS";;
  *) echo "usage: $0 publish [n] | restore" >&2; exit 2;;
esac
