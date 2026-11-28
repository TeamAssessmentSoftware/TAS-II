#!/bin/sh
# Closes TAS II's ports when the package is removed, but not when it is only being upgraded
# (deb passes "upgrade", rpm passes the number of versions left, which is 1 during an upgrade).
case "${1:-}" in
    upgrade|1) exit 0 ;;
esac
[ -x /usr/sbin/ufw ] && ufw delete allow "TAS II" >/dev/null 2>&1
if command -v firewall-cmd >/dev/null 2>&1 && firewall-cmd --state >/dev/null 2>&1; then
    firewall-cmd --permanent --remove-service=tas-ii >/dev/null 2>&1 && firewall-cmd --reload >/dev/null 2>&1
elif command -v firewall-offline-cmd >/dev/null 2>&1; then
    firewall-offline-cmd --remove-service=tas-ii >/dev/null 2>&1
fi
rm -f /etc/ufw/applications.d/tas-ii /etc/firewalld/services/tas-ii.xml
exit 0
