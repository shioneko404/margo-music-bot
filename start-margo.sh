#!/usr/bin/env sh
# 瑪格啟動檔（Mac / Linux）
# 音量：改 -Dmargo.gain 的數字（0.13 = 約原版的 13%，0.5 = 一半，1 = 原版音量）
cd "$(dirname "$0")" || exit 1
exec java -Xmx1g -Dmargo.gain=0.13 -jar NextVoiceCord.jar --nogui
