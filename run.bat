@echo off
REM Usage:  .\run.bat gui     -> open the desktop app (starts the server automatically if needed)
REM         .\run.bat         -> compile and start only the server on port 8080
REM         .\run.bat demo    -> compile and run the automatic demo (no GUI)
cd /d "%~dp0"
if not exist out mkdir out
javac -d out *.java
if errorlevel 1 goto compile_failed
if /i "%1"=="gui" goto run_gui
if /i "%1"=="demo" goto run_demo
java -cp out Main %*
goto end
:run_gui
java -cp out Gui
goto end
:run_demo
java -cp out Demo
goto end
:compile_failed
echo Compilation failed. Make sure a JDK 11 or newer is installed - check with: javac -version
exit /b 1
:end
