#!/usr/bin/env bash
# Pause (suspend) or resume the Fabric capacity behind the demo, to stop paying for idle compute.
# Billing for an F-SKU stops while it is suspended; OneLake storage is still billed.
#
#   ./fabric/capacity.sh status|pause|resume
#
# Needs: az login, and Contributor on the capacity resource. Settings come from the environment:
#   AZ_SUBSCRIPTION_ID, AZ_RESOURCE_GROUP, FABRIC_CAPACITY_NAME
set -euo pipefail
: "${AZ_SUBSCRIPTION_ID:?}" "${AZ_RESOURCE_GROUP:?}" "${FABRIC_CAPACITY_NAME:?}"
API="2023-11-01"
ID="/subscriptions/${AZ_SUBSCRIPTION_ID}/resourceGroups/${AZ_RESOURCE_GROUP}/providers/Microsoft.Fabric/capacities/${FABRIC_CAPACITY_NAME}"

case "${1:-status}" in
  status) az rest --method get --url "https://management.azure.com${ID}?api-version=${API}" --query "properties.state" -o tsv ;;
  pause)  az rest --method post --url "https://management.azure.com${ID}/suspend?api-version=${API}" && echo "suspend requested" ;;
  resume) az rest --method post --url "https://management.azure.com${ID}/resume?api-version=${API}" && echo "resume requested" ;;
  *) echo "usage: $0 status|pause|resume" >&2; exit 2 ;;
esac
