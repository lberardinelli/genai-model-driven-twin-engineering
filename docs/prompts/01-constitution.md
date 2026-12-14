/speckit-constitution Principles for aml2pmif, a from-zero implementation of the model-transformation chain described in the paper inputs/paper.pdf.
1. Faithful to the paper: every mapping rule names the section of the paper it implements; where the paper is silent, the choice is recorded as an assumption in the spec.
2. Fixed, pinned stack: model transformations in Epsilon ETL (org.eclipse.epsilon from Maven Central, one pinned version), run by a small Java 21 command-line runner built with Maven; orchestration, JMT input/output and reports in Python 3.12 (standard library plus pinned packages in requirements.txt); simulation with JMT 1.5.0 (inputs/JMT-singlejar-1.5.0.jar) with a fixed seed.
3. Third-party inputs come only from inputs/ (listed in inputs/README.md) and are never committed; no other existing implementation of this chain is used or looked up.
4. Test-first and verifiable: every user story has an automated test; scripts/check.sh runs every test of the project and must pass after every task. The acceptance oracle is analytic: for every station, the simulated utilization is within 5% of the sum over workloads of arrival rate x visits x service time.
5. Simple: one command runs the whole chain; small files; no speculative features.
6. Reproducible in a sandbox: commands can write only inside the repository; Maven runs as inputs/apache-maven-3.9.12/bin/mvn with -Dmaven.repo.local=.m2/repository; Python packages go in .venv; network only to Maven Central and PyPI.
7. Code, comments and docs in English; code under the Apache-2.0 licence.
This is a headless session: do not ask questions, write .specify/memory/constitution.md and stop.
