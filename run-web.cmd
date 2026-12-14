@echo off
cd /d "%~dp0"
if not exist out mkdir out
javac -encoding utf8 --release 17 -d out Main.java Shop.java Database.java Csv.java Extras.java WebServer.java
if errorlevel 1 exit /b 1
java -cp "out;lib/*" WebServer