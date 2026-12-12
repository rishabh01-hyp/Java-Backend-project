@echo off
cd /d "%~dp0"
if not exist out mkdir out
javac --release 17 -d out Main.java Shop.java Database.java Csv.java WebServer.java
if errorlevel 1 exit /b 1
java -cp "out;lib/*" WebServer
