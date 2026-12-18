#!/bin/bash
# Usage:  ./run.sh gui       -> open the desktop app (starts the server automatically if needed)
#         ./run.sh           -> compile and start only the server on port 8080
#         ./run.sh demo      -> compile and run the automatic demo (no GUI)
cd "$(dirname "$0")"
mkdir -p out
javac -d out *.java || { echo "Compilation failed. Install a JDK (11+) and check: javac -version"; exit 1; }
case "$1" in
    gui)  java -cp out Gui ;;
    demo) java -cp out Demo ;;
    *)    java -cp out Main "$@" ;;
esac
