@echo off
setlocal
set "APP_HOME=%~dp0"
set "WRAPPER_JAR=%APP_HOME%gradle\wrapper\gradle-wrapper.jar"
set "WRAPPER_HASH=cb0da6751c2b753a16ac168bb354870ebb1e162e9083f116729cec9c781156b8"
powershell -NoProfile -NonInteractive -Command "$ErrorActionPreference='Stop'; $p=$env:WRAPPER_JAR; if (!(Test-Path -LiteralPath $p)) { $tmp=$p+'.'+[guid]::NewGuid().ToString()+'.tmp'; try { New-Item -ItemType Directory -Force -Path (Split-Path $p) | Out-Null; Invoke-WebRequest -UseBasicParsing -Uri 'https://raw.githubusercontent.com/gradle/gradle/v8.7.0/gradle/wrapper/gradle-wrapper.jar' -OutFile $tmp; if ((Get-FileHash -Algorithm SHA256 -LiteralPath $tmp).Hash -ne $env:WRAPPER_HASH) { throw 'Gradle wrapper checksum mismatch' }; Move-Item -LiteralPath $tmp -Destination $p -Force } finally { Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue } }; if ((Get-FileHash -Algorithm SHA256 -LiteralPath $p).Hash -ne $env:WRAPPER_HASH) { throw 'Gradle wrapper checksum mismatch' }"
if errorlevel 1 exit /b 1
if defined JAVA_HOME (set "JAVA_EXE=%JAVA_HOME%\bin\java.exe") else (set "JAVA_EXE=java.exe")
cd /d "%APP_HOME%"
"%JAVA_EXE%" -classpath "%WRAPPER_JAR%" org.gradle.wrapper.GradleWrapperMain %*
exit /b %ERRORLEVEL%
