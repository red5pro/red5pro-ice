## Summary

<!-- What changes and why. -->

## Testing

<!-- `mvn verify -DskipTests=false` result; integration tests (Docker, coturn) or manual checks against a Red5 Pro server if relevant. -->

## Checks

- [ ] No secrets, credentials or TURN passwords added (tests use their own throwaway values)
- [ ] Sources formatted with `Red5Pro-formatter.xml`
- [ ] Version bumped in `pom.xml` and `Agent.VERSION` together, if this is a release
- [ ] No internal links, customer names or environment details
