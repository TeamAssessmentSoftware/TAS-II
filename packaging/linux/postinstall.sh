#!/bin/sh
# Opens TAS II's ports in UFW or firewalld when the package is installed or upgraded.
/opt/tas-ii/lib/tas-ii-firewall add || true
