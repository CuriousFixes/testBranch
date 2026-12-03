# Artifact and publication preparation

```powershell
mvn -Partifacts install -DskipTests "-Dinvoker.skip=true"
```

This attaches binary, source and Javadoc JARs locally. This preparation command skips execution and is not test evidence. Artifacts appear in module `target` directories and the local Maven repository under `io/curiousfixes`. Independent consumers compile against staged JARs in an isolated repository.

The parent supplies license/SCM/developer metadata, an `artifacts` profile and a separate `central-release` profile for GPG signing and Sonatype Central. Upload defaults to disabled through `testbranch.central.skipUpload=true`; automatic publishing is also disabled.

No upload/publication was performed. Before publication, obtain explicit authorization, verify namespace ownership, select a release version, configure signing and the `central` server token outside the repository, resolve qualification blockers and review the signed bundle. Changing upload settings/deploying is a separate release action. Never commit keys/tokens.

[Sonatype Maven publishing](https://central.sonatype.org/publish/publish-portal-maven/).
