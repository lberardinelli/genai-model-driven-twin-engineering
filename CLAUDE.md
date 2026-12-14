# Notes for agent sessions

- Run Maven only through `scripts/check.sh`, or with the same arguments it builds: in the sandbox,
  Maven reaches Maven Central only through the proxy in `https_proxy`, which `check.sh` hands to
  Maven with `-s build/maven-settings.xml`. A plain `mvn` call fails on DNS.
