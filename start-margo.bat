@echo off
chcp 65001 >nul
REM 瑪格啟動檔（Windows）
REM 音量：改 -Dmargo.gain 的數字（0.13 = 約原版的 13%，0.5 = 一半，1 = 原版音量）
cd /d "%~dp0"
java -Xmx1g -Dmargo.gain=0.13 -jar NextVoiceCord.jar --nogui
echo.
echo 瑪格已經停止了。按任意鍵關閉這個視窗。
pause >nul
