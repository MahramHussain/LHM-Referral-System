# LHM Patient Referral Management System

UC-01 covers sending referrals to external medical centres. All records, gateways and notifications are simulated. Technical confirmation is separate from clinical acceptance.

## Run on Windows

Set JAVA_HOME to a JDK supporting Java 17 and PowerShell in the directory containing pom.xml. The first build needs access to Maven Central.

~~~powershell
.\mvnw.cmd clean verify
java -cp target/classes uk.ac.lhm.referral.app.Main
~~~

The demonstration runs twelve scenarios. The JUnit tests cover access control, document selection, delivery, reconciliation and notification. The formal specification is in [uc01.ocl](docs/ocl/uc01.ocl). The [model dictionary](docs/ocl/task2-model-dictionary.md) maps its terms to Java. Maven runs the Java tests. It does not evaluate OCL.
