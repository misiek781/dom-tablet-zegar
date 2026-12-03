@echo off
where gradle >nul 2>nul
if errorlevel 1 (
  echo Gradle was not found. Install Gradle 8.9 or run the supplied GitHub Actions workflow. 1>&2
  exit /b 1
)
gradle %*
