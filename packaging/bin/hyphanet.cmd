@echo off
setlocal
set "DIR=%~dp0.."
if defined JAVA_HOME (set "JAVA=%JAVA_HOME%\bin\java.exe") else (set "JAVA=java")
"%JAVA%" -jar "%DIR%\lib\hyphanet.jar" %*
