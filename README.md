# 🎵 瑪格 Margo — 自己架一隻 Discord 音樂機器人

瑪格是[「魔女機器人」系列](https://github.com/shioneko404/witch-bots)裡負責放音樂的那一位：在語音頻道播 YouTube、Spotify、SoundCloud，有點歌、排隊、投票跳過、DJ 身分組這些功能，全中文介面。

這個專案是 [NextVoiceCord](https://github.com/xx445469/NextVoiceCord) 的修改版。照著下面的教學一步一步做，你也能在自己的伺服器養一隻瑪格。

> 這是粉絲自製的專案，與《魔法少女ノ魔女裁判》及其官方沒有任何關係。瑪格的名字取自該作角色，**角色圖片的版權屬於原作**，所以這裡不附頭像，請自己準備。

**目錄**

- [瑪格和原版有什麼不同](#瑪格和原版有什麼不同)
- [你需要準備](#你需要準備)
- [步驟一：建立 Discord 機器人](#步驟一建立-discord-機器人)
- [步驟二：安裝 Java](#步驟二安裝-java)
- [步驟三：下載瑪格](#步驟三下載瑪格)
- [步驟四：修改設定檔](#步驟四修改設定檔)
- [步驟五：啟動](#步驟五啟動)
- [步驟六：邀請瑪格進伺服器](#步驟六邀請瑪格進伺服器)
- [步驟七：讓瑪格 24 小時開著](#步驟七讓瑪格-24-小時開著雲端主機)
- [常用指令](#常用指令)
- [調整音量和其他設定](#調整音量和其他設定)
- [YouTube 播不了怎麼辦](#youtube-播不了怎麼辦)
- [自己從原始碼建置](#自己從原始碼建置進階)
- [授權與致謝](#授權與致謝)

---

## 瑪格和原版有什麼不同

| 修改 | 說明 |
|---|---|
| **代理真的會套到 YouTube** | 原版的代理設定其實沒有作用在 YouTube 上（設定得太早，YouTube 模組也沒接上）。雲端主機的 IP 被 YouTube 擋掉時，這個修正讓住宅代理真的派得上用場。 |
| **整體音量調小** | 原版音量太大聲。瑪格預設把整體音量降到原版的 13%（`/volume 100` 大約等於原版的 `/volume 13`），開著聊天也不吵；覺得太小聲可以用啟動參數 `-Dmargo.gain` 調大。 |
| **`/play` 打字時不去搜尋** | 原版每打一個字就去 YouTube 搜尋一次，網路一慢就出現「應用程式沒有回應」，還會拖慢真正的點歌。瑪格改成直接用你打的字，按下 Enter 才搜尋。 |
| **較新的 YouTube 擷取模組** | Releases（發行版本）裡的 jar 換成實測可以播放的 `youtube-source` 快照版本。 |
| **掛機頻道 `/home`** | 管理員可以指定瑪格平常待的語音頻道（中文介面是 `/掛機頻道`）。她不在語音頻道時（被中斷連線、主機重開），大約 15 秒內會自己回去。不選頻道就是取消。設定存在 `margo-home.json`。 |
| **閒著時會跟過去** | 瑪格閒著（沒在播歌，或她那邊沒人在聽）時，在別的語音頻道點歌，她會跟過去；原版會叫你先到她的頻道。 |
| **下載成 MP3 `/download`** | 貼 YouTube、Bilibili 或 Spotify 單曲連結（或直接打關鍵字），瑪格會把歌轉成 MP3 傳到頻道裡（中文介面是 `/下載`）。超過伺服器附件上限的歌會直接拒絕。需要另外安裝 yt-dlp 和 ffmpeg，見 [下載音樂](#下載音樂download)。 |
| **朗讀頻道 `/ttschannel`** | 管理員指定一個文字頻道（中文介面是 `/朗讀頻道`），有人在那裡打字、而且人在語音頻道，瑪格就用 Google 的中文語音念出來；放歌時不念。需要 Google Cloud 的 API 金鑰，見 [朗讀頻道](#朗讀頻道ttschannel)。 |
| **留在頻道時不會被踢出去** | 設定 `voice.stayInChannel = true` 時，`/stop` 和「只剩瑪格一個人」也只會停歌、清空清單，人會留在語音頻道（原版這兩種情況還是會離開）。 |

改過的地方在程式碼裡都標有「瑪格本機修改」註解。

---

## 你需要準備

- **一台能一直開著的電腦或雲端主機**：Windows、Mac、Linux 都可以。電腦關機瑪格就會下線。
  - 用家裡的電腦最簡單，YouTube 幾乎不會擋家用網路。
  - 用雲端主機（VPS）可以 24 小時開著，但 YouTube 常常擋機房的 IP，見 [YouTube 播不了怎麼辦](#youtube-播不了怎麼辦)。
  - 記憶體至少 1GB 可用。
- **Java 25 或更新版本**（下面教你裝）。
- **一個 Discord 帳號**，以及你要放瑪格的伺服器的「管理伺服器」權限。

---

## 步驟一：建立 Discord 機器人

1. 打開 [Discord Developer Portal](https://discord.com/developers/applications)（Discord 開發者平台），登入後按右上角的「**＋ 建立**」（英文介面是 Create）→「**建立空白應用程式**」（Create blank app）。也可以直接按「應用程式」標題旁的「**新建應用程式**」（New Application）。
   - 取個名字（例如「瑪格」）。如果有「**團隊**」（Team）選項，保持「**個人**」（Personal）就好，**不用建立團隊**。
   - 按「**建立**」（Create）就完成了，按下去就代表同意 Discord 的開發人員條款。
2. 在「**一般資訊**」（General Information）頁，記下「**應用程式 ID**」（Application ID），步驟六會用到。
3. 點左邊的「**機器人**」（Bot）：
   - 換上你準備好的頭像和名字。
   - 按「**重設權杖**」（Reset Token），跳出確認視窗時按「**確定要做！**」（Yes, do it!），再複製出現的權杖（Token）。
     > ⚠️ 權杖（Token）就是機器人的密碼。不要給任何人、不要貼到聊天室、不要上傳到 GitHub。外洩了就回來按「重設權杖」換一組。
   - 往下找到 **Privileged Gateway Intents**（特權意圖，中文介面也是顯示英文），打開 **Message Content Intent**（讀取訊息內容），再按下方的「**儲存變更**」（Save Changes）。
   - 如果想讓別人也能邀請你的瑪格，打開「**公開機器人**」（Public Bot）；只給自己伺服器用就關掉。
4. 順便拿你自己的 **Discord 使用者 ID**（步驟四會用到）：Discord 的「使用者設定 → 進階」打開 **開發者模式**，然後在任何地方對自己的名字按右鍵 →「複製使用者 ID」。

---

## 步驟二：安裝 Java

瑪格需要 **Java 25 以上**。

- **Windows / Mac**：到 [Adoptium](https://adoptium.net/temurin/releases/?version=25) 下載 **Temurin 25** 的安裝檔（Windows 選 `.msi`、Mac 選 `.pkg`），一路按「Next」（下一步）。安裝時如果有「Set JAVA_HOME」（設定 JAVA_HOME）、「Add to PATH」（加入 PATH）的選項，都勾起來。
- **Ubuntu / Debian**：
  ```bash
  sudo apt update
  sudo apt install openjdk-25-jre-headless
  ```
  系統太舊找不到這個套件的話，照 [Adoptium 的 Linux 說明](https://adoptium.net/installation/linux/) 加入他們的套件庫再裝。

裝好後打開終端機（Windows 是「命令提示字元」或 PowerShell）輸入：

```bash
java -version
```

看到 `25` 或更大的數字就成功了。

---

## 步驟三：下載瑪格

1. 到本專案的 **[Releases](https://github.com/shioneko404/margo-music-bot/releases/latest)**（發行版本）頁面，在「**Assets**」（附件）底下下載這三個檔案：
   - `NextVoiceCord.jar`：瑪格本體
   - `start-margo.bat`：Windows 啟動檔
   - `start-margo.sh`：Mac / Linux 啟動檔
2. 建立一個新資料夾（例如 `margo`），把它們放進去。

---

## 步驟四：修改設定檔

1. 在 `margo` 資料夾裡打開終端機（Windows：在資料夾空白處按住 Shift 再按右鍵 →「在終端機中開啟」；Windows 10 是「在這裡開啟 PowerShell 視窗」），執行：
   ```bash
   java -jar NextVoiceCord.jar generate-config
   ```
   資料夾裡會多出一個 `config.txt`。
2. 用記事本（建議用 [VS Code](https://code.visualstudio.com/) 或 Notepad++）打開 `config.txt`，找到下面這些地方改掉：

   ```hocon
   discord {
     token = "貼上步驟一的 Token"
     owner = 你的Discord使用者ID
   }
   ```
   ```hocon
   ui {
     language = "ZHTW"
   }
   ```
   ```hocon
   gui {
     enabled = false
   }
   ```

   - `owner` 是數字，**不要**加引號；`token` 要加引號。
   - `language = "ZHTW"` 讓瑪格說繁體中文。
   - `gui.enabled = false` 是不開桌面視窗。家裡電腦想看視窗可以設成 `true`，雲端主機一定要 `false`。
3. 存檔。

其他常用設定（不改也能用）：

| 設定 | 說明 |
|---|---|
| `voice.stayInChannel` | 歌放完要不要留在語音頻道。預設 `false`（放完就離開）；想讓瑪格一直待在頻道裡就改成 `true`，搭配 `/home` 指定她待的頻道。 |
| `voice.aloneTimeUntilStopSeconds` | 語音頻道只剩瑪格時，幾秒後自動離開並清空清單（`stayInChannel = true` 時只停歌、清空清單，人會留著）。預設 `10`，`0` 是不處理。覺得太快可以改成 `60`。 |
| `playback.skipRatio` | 投票跳過需要多少比例的人同意，例如 `0.55`。 |
| `playback.maxTrackSeconds` | 單首歌最長幾秒，`0` 是不限制。 |

設定檔裡每個項目上面都有英文註解，可以照著改。

---

## 步驟五：啟動

- **Windows**：雙擊 `start-margo.bat`。會開一個黑色視窗顯示紀錄，**不要關掉它**，關掉瑪格就下線了。
- **Mac / Linux**：在資料夾裡執行
  ```bash
  chmod +x start-margo.sh
  ./start-margo.sh
  ```

紀錄裡出現 `[JDA]: Finished Loading!` 就是上線了。第一次啟動會自動註冊斜線指令，通常幾分鐘內就會出現在 Discord（最久可能要等一小時）。

---

## 步驟六：邀請瑪格進伺服器

把下面網址的 `你的ApplicationID` 換成步驟一記下的應用程式 ID（Application ID），貼到瀏覽器打開，選你的伺服器：

```
https://discord.com/oauth2/authorize?client_id=你的ApplicationID&permissions=274948549696&scope=bot+applications.commands
```

這條網址已經勾好瑪格需要的權限：檢視頻道、傳送訊息、在討論串中傳送訊息、嵌入連結、附加檔案、讀取訊息歷史、管理訊息、新增反應、使用外部表情符號、連接語音、在語音中發言、更改暱稱。

> 💡 想讓別人在瑪格的個人檔案上直接按「新增應用程式」：到 Developer Portal 左邊的「**安裝**」（Installation）頁：「**安裝背景**」（Installation Contexts）只勾「**公會安裝**」（Guild Install，就是安裝到伺服器）；「**安裝連結**」（Install Link）選「**Discord 提供的連結**」（Discord Provided Link）；「**預設安裝設定**」（Default Install Settings）的「**範圍**」（Scopes）勾 `bot`、`applications.commands`，「**權限**」（Permissions）勾上面那些。（要先打開「公開機器人」。）

---

## 步驟七：讓瑪格 24 小時開著（雲端主機）

在 Linux 主機上，建議用 [pm2](https://pm2.keymetrics.io/) 讓瑪格當機自動重開、主機重開機也會自動啟動：

```bash
# 安裝 Node.js 後再裝 pm2
sudo npm install -g pm2

# 在 margo 資料夾裡啟動瑪格
pm2 start "$(which java)" --name margo --interpreter none -- -Xmx1g -Dmargo.gain=0.13 -jar NextVoiceCord.jar --nogui

# 設定開機自動啟動
pm2 save
pm2 startup        # 照它印出來的那行指令再執行一次
```

常用操作：`pm2 logs margo` 看紀錄、`pm2 restart margo` 重開、`pm2 stop margo` 停止。

> ⚠️ 要改 `-Dmargo.gain` 之類的啟動參數時，`pm2 restart` 不會套用新參數，要先 `pm2 delete margo` 再重新 `pm2 start`。

---

## 常用指令

**所有人都能用（要先進語音頻道）**

| 指令 | 作用 |
|---|---|
| `/play 歌名或網址` | 點歌。打關鍵字會直接播第一個搜尋結果，怕放錯歌就貼連結 |
| `/search 關鍵字` | 搜尋並從結果裡挑 |
| `/skip` | 投票跳過這首 |
| `/queue` | 看播放清單 |
| `/nowplaying` | 現在播什麼 |
| `/shuffle` | 打亂清單 |
| `/remove 編號` | 移除自己點的歌 |
| `/seek 時間` | 跳到指定時間 |

**所有人都能用（不用進語音頻道）**

| 指令 | 作用 |
|---|---|
| `/download 網址或關鍵字` | 把一首歌下載成 MP3 傳到頻道（中文介面是 `/下載`），見 [下載音樂](#下載音樂download) |

**DJ 指令（需要 DJ 身分組或「管理伺服器」權限）**

| 指令 | 作用 |
|---|---|
| `/pause` | 暫停／繼續 |
| `/stop` | 停止並清空清單 |
| `/volume 0-150` | 音量 |
| `/repeat` | 循環模式 |
| `/skipto 編號` | 直接跳到第幾首 |
| `/forceskip` | 強制跳過 |
| `/forceremove 成員` | 移除某人點的所有歌 |

**管理員設定**

| 指令 | 作用 |
|---|---|
| `/setdj 身分組` | 指定 DJ 身分組（選 @everyone 就是所有人都能用 DJ 指令） |
| `/settc`、`/setvc` | 限制只能在某個文字／語音頻道使用 |
| `/home 語音頻道` | 設定瑪格平常待的語音頻道（掛機頻道）；不選頻道就是取消 |
| `/ttschannel 文字頻道` | 設定朗讀頻道（中文介面是 `/朗讀頻道`），見 [朗讀頻道](#朗讀頻道ttschannel)；不選頻道就是取消 |
| `/settings` | 查看所有設定 |

完整清單在 Discord 輸入 `/help` 就看得到。

---

## 下載音樂（/download）

`/download`（中文介面是 `/下載`）會把一首歌轉成 192kbps 的 MP3，直接當附件傳到頻道。

| 可以貼什麼 | 說明 |
|---|---|
| YouTube 網址 | `youtube.com`、`youtu.be`、`music.youtube.com` 的單一影片 |
| Bilibili 網址 | `bilibili.com/video/...`、`b23.tv` 短網址，或直接貼 BV 號 |
| Spotify 單曲 | 用 Spotify 查出「歌手 - 歌名」，再到 YouTube 搜尋第一個結果下載（Spotify 本身不能下載）。需要先設定 `config.txt` 的 `spotify.clientId`、`clientSecret`。專輯、歌單、藝人不接受 |
| 關鍵字 | 直接下載 YouTube 搜尋的第一個結果 |

- **長度上限看伺服器的附件上限**：沒加成（boost）或 1 級是 10 MB，大約 7 分鐘以內的歌；2 級 50 MB；3 級 100 MB。超過就直接拒絕，不會降音質。直播也不能下載。
- **每個人 60 秒只能下載一首，整台主機同時最多下載 2 首**（可以用下面的啟動參數調整）。下載失敗不會算冷卻。
- **有設定住宅代理的話**，YouTube 和 Spotify（實際是從 YouTube 下載）的下載也會走代理，一首大約用掉 4～8 MB 流量，跟播歌共用；Bilibili 一律直連，不吃代理流量。
- **版權**：YouTube 等網站的服務條款大多不允許下載內容。請只下載你有權利使用的音樂；下載的內容由架設和使用瑪格的人自行負責。

### 要先安裝 yt-dlp 和 ffmpeg

瑪格是叫外部的 [yt-dlp](https://github.com/yt-dlp/yt-dlp) 下載、[ffmpeg](https://ffmpeg.org/) 轉成 MP3。沒裝的話，`/download` 會回「主機沒有安裝 yt-dlp」，其他功能照常。YouTube 還需要一個 JavaScript 執行環境（Deno 或 Node.js 其中一個）來解影片的簽章。

- **Windows**：開「終端機」（Terminal）或「PowerShell」，依序執行：
  ```powershell
  winget install yt-dlp.yt-dlp
  winget install Gyan.FFmpeg
  winget install DenoLand.Deno
  ```
  裝完**關掉終端機再重開**，然後重新啟動瑪格（`start-margo.bat`），新裝的程式才找得到。
- **Mac**（需要 [Homebrew](https://brew.sh/)）：
  ```bash
  brew install yt-dlp ffmpeg deno
  ```
- **Linux（Ubuntu / Debian）**：ffmpeg 用 apt 裝；yt-dlp 不要用 apt 的版本（太舊，YouTube 常常抓不到），改用 [uv](https://docs.astral.sh/uv/) 或 pipx 裝最新版：
  ```bash
  sudo apt install ffmpeg nodejs
  uv tool install "yt-dlp[default]"   # 或 pipx install "yt-dlp[default]"
  ```

裝好後在終端機輸入 `yt-dlp --version` 和 `ffmpeg -version`，有出現版本號就可以了。

**用 pm2、systemd 之類跑瑪格時**，它們的 PATH 可能不含 `~/.local/bin`，瑪格會找不到 yt-dlp。這時在啟動參數加上完整路徑，例如 `-Dmargo.ytdlp=/home/你的帳號/.local/bin/yt-dlp`。

yt-dlp 要常常更新，YouTube 改版後舊版常常抓不到。更新方式：Windows `winget upgrade yt-dlp.yt-dlp`、Mac `brew upgrade yt-dlp`、Linux `uv tool upgrade yt-dlp`。

---

## 朗讀頻道（/ttschannel）

管理員用 `/ttschannel 文字頻道`（中文介面是 `/朗讀頻道`）指定一個頻道後：

- 有人在那個頻道打字，**而且他人在語音頻道裡**，瑪格就會到他的語音頻道把訊息念出來。不選頻道就是取消。
- **瑪格在放歌時不念**（有歌在播，或播放清單不是空的）。歌一開始播，還沒念完的也會停掉。
- 瑪格閒著、但在別的語音頻道時，會換到說話的人那裡（跟點歌時「閒著會跟過去」一樣）。
- 訊息一則一則排隊念。換人說話（或同一個人隔了兩分鐘）時，前面會加「某某說」。
- 網址念「連結」、附件念「附件」、貼圖念「貼圖」、防雷文字念「劇透」、自訂表情只念名字；太長的訊息只念前 200 個字。
- 只支援 `playback.engine = "lavaplayer"`（預設值）。

聲音用 [Google Cloud Text-to-Speech](https://cloud.google.com/text-to-speech)。台灣中文的聲音有 WaveNet（`cmn-TW-Wavenet-A` 女聲、`-B`、`-C` 男聲）和比較機械的 Standard（`cmn-TW-Standard-A/B/C`）。**WaveNet 和 Standard 每個月合計 400 萬字免費**，超過每 100 萬字 4 美元（[官方價目表](https://cloud.google.com/text-to-speech/pricing)，空格和換行也算字數）。

瑪格會把這個月送去 Google 的字數記在 `margo-tts-usage.json`，到 `tts.monthlyCharacterLimit`（預設 350 萬字）就暫停朗讀、在朗讀頻道說一聲，下個月 1 號（美國太平洋時間，跟 Google 帳單一樣）自動恢復。免費額度是**整個帳單帳戶**共用的：同一個帳單帳戶在別的地方也用 Text-to-Speech 的話，請把上限調低。

### 設定 Google Cloud 金鑰

需要一個 Google Cloud 專案，而且專案要**連結帳單帳戶**（就算只用免費額度，Google 也要求先設定帳單）。

1. 打開 [Google Cloud 控制台](https://console.cloud.google.com/)，在最上面的專案選單選好要用的專案（沒有的話按「**新增專案**」（New Project）建一個）。
2. **確認帳單**：左上選單 ☰ →「**帳單**」（Billing）。如果顯示專案沒有帳單帳戶，按「**連結帳單帳戶**」（Link a billing account）。
3. **啟用 API**：打開 [Cloud Text-to-Speech API 的頁面](https://console.cloud.google.com/apis/library/texttospeech.googleapis.com)，確認上面選的是同一個專案，按「**啟用**」（Enable）。
4. **建立 API 金鑰**：左上選單 ☰ →「**API 和服務**」（APIs & Services）→「**憑證**」（Credentials）→ 上方「**建立憑證**」（Create credentials）→「**API 金鑰**」（API key）。
5. **限制金鑰只能用在文字轉語音**：在剛建立的金鑰按「**編輯 API 金鑰**」（Edit API key），「**API 限制**」（API restrictions）選「**限制金鑰**」（Restrict key），下拉選單只勾「**Cloud Text-to-Speech API**」，按「**儲存**」（Save）。這樣就算金鑰外流，也只能拿來轉語音。
6. （建議）**設定預算提醒**：☰ →「**帳單**」（Billing）→「**預算與快訊**」（Budgets & alerts）→「**建立預算**」（Create budget），金額填 1 美元，超過時會寄信通知你。
7. 打開瑪格的 `config.txt`，把金鑰貼到 `tts` 區段（也可以改用環境變數 `MARGO_TTS_GOOGLE_API_KEY`）：
   ```hocon
   tts {
     googleApiKey = "貼上你的金鑰"
     voice = "cmn-TW-Wavenet-A"
     monthlyCharacterLimit = 3500000
     volume = 40
     maxLength = 200
   }
   ```
   舊的 `config.txt` 沒有這個區段的話，用新版瑪格啟動一次就會自動加上（原本的檔案會備份成 `config.txt.bak`）。
8. 重新啟動瑪格，在 Discord 輸入 `/ttschannel` 選一個頻道。沒填金鑰時，這個指令會回「還沒設定」。

**金鑰是憑證**：不要貼到聊天室、不要上傳到 GitHub，也不要把 `config.txt` 傳給別人。

| 設定 | 預設 | 說明 |
|---|---|---|
| `tts.googleApiKey` | 空的 | Google Cloud 的 API 金鑰。空的就是不開朗讀 |
| `tts.voice` | `cmn-TW-Wavenet-A` | 聲音名稱，可以換成上面列的其他聲音 |
| `tts.monthlyCharacterLimit` | `3500000` | 這個月用到幾個字就暫停。`0` 是不限制（超過免費額度會被收費） |
| `tts.volume` | `40` | 朗讀音量（0-150，100 是原音量）。音樂整體已經調小，40 大約跟音樂差不多大聲 |
| `tts.maxLength` | `200` | 一則訊息最多念幾個字 |

---

## 調整音量和其他設定

這些是瑪格版才有的啟動參數，加在 `java` 和 `-jar` 中間（Windows 改 `start-margo.bat`、Linux 改 `start-margo.sh` 或 pm2 指令）：

| 參數 | 預設 | 作用 |
|---|---|---|
| `-Dmargo.gain=0.13` | `0.13` | 整體音量倍率。`0.13` 約是原版音量的 13%，`0.5` 是一半，`1` 是原版音量；數字越小越小聲。 |
| `-Dmargo.autocompleteSearch=true` | 關閉 | 恢復原版「打字時跳出 YouTube 搜尋建議」。家用網路夠快可以打開。 |
| `-Dmargo.ytdlp=路徑` | `yt-dlp` | `/download` 用的 yt-dlp 位置。在 PATH 裡就不用設。 |
| `-Dmargo.ffmpeg=路徑` | 自動找 | ffmpeg 的位置（檔案或資料夾）。在 PATH 裡就不用設。 |
| `-Dmargo.downloadCooldown=60` | `60` | `/download` 每個人的冷卻秒數。 |
| `-Dmargo.downloadSlots=2` | `2` | 整台主機同時最多下載幾首。 |

`/volume` 是在這個整體音量之上再調整，適合臨時調大調小；`-Dmargo.gain` 適合一次設定好整體的基準。

---

## YouTube 播不了怎麼辦

### 症狀

點 YouTube 的歌時出現「**Sign in to confirm you're not a bot**」（請登入以確認你不是機器人）、一直載入失敗，或只有部分影片能播。這代表 **YouTube 擋了你主機的 IP**，雲端主機（機房 IP）特別常見。

### 解法一：用家裡的電腦跑

家用網路幾乎不會被擋，最簡單。

### 解法二：住宅代理（雲端主機適用）

讓瑪格連 YouTube 時透過「住宅代理」，看起來就像一般家用網路。住宅代理要付費，通常依流量計費，**一小時音樂大約用掉 60～70MB**。

在 `config.txt` 找到這兩個區段修改：

```hocon
proxy {
  host = "代理商給你的主機"
  port = 代理商給你的埠號
  username = "代理帳號"
  password = "代理密碼"
  lavaplayer = true
  jda = false
  github = false
}
```
```hocon
performance {
  frameBufferMs = 5000
}
```

- `lavaplayer = true` 是讓播放音樂的連線走代理。這正是瑪格版修好的地方：原版這裡設了也不會套到 YouTube。
- `frameBufferMs = 5000` 是先緩衝 5 秒的音樂，代理比較慢時才不會斷斷續續。
- 代理節點選**離主機近、速度快**的國家，例如主機在德國就選德國節點。距離太遠（例如歐洲主機配台灣節點）可能慢到斷音、指令逾時。
- **怎麼確認代理有生效**：故意把密碼改錯再重開瑪格，YouTube 應該要播不了；改回正確密碼就能播，代表代理真的有在用。

#### 要買哪種代理？

| 挑選重點 | 說明 |
|---|---|
| **類型** | 買「**動態住宅代理**」（英文是 Rotating Residential Proxy），按流量（GB）計費。**不要買機房代理**（Datacenter Proxy），YouTube 一樣會擋 |
| **用量** | 一小時音樂約 60～70MB，**1GB 大約能聽 15 小時**。先買最小的方案試用就好 |
| **國家** | 要能指定國家，選跟主機同一國或鄰近的國家 |
| **固定 IP** | 要支援「固定工作階段」（Sticky Session），讓一首歌播放期間 IP 不會一直換 |

瑪格目前實際在用的是 **NovProxy 的動態住宅代理**（2026 年 12 月購買時約 1.1 美元／GB，價格以官網為準；這不是業配，只是我們實測可用）。主機在德國時的設定範例：

```hocon
proxy {
  host = "us.novproxy.io"
  port = 1000
  username = "你的帳號-region-DE-sid-margo1-t-30"
  password = "你的密碼"
  lavaplayer = true
  jda = false
  github = false
}
```

- `region-DE`：用德國的 IP。換成你主機所在國家的代碼，例如美國 `US`、日本 `JP`。
- `sid-margo1`：工作階段名稱，隨便取；名稱相同就會盡量沿用同一個 IP。
- `t-30`：同一個 IP 最多用 30 分鐘才換。
- 實測（主機在德國柏林）：用台灣 IP 只有約 100KB/s，會斷音、指令逾時；用德國或美國 IP 約 650KB/s，YouTube 都能順利播放。
- 某個入口主機連不上的話（我們從德國連新加坡入口就連不上），改用官網列出的其他入口。
- 帳號、密碼和入口主機的格式以代理商後台顯示的為準；換別家代理商也可以，照上面的挑選重點選就好。

### 解法三：poToken 或 OAuth

`config.txt` 的 `playback.youtube` 區段可以填 `poToken`／`visitorData`，或把 `useOAuth` 設成 `true` 用 Google 帳號登入。做法請參考 [youtube-source 的說明](https://github.com/lavalink-devs/youtube-source#using-a-potoken)。

> 用 OAuth 時建議開一個**新的 Google 帳號**，不要用你的主要帳號，避免被 YouTube 停權時連累。

---

## 自己從原始碼建置（進階）

需要 **JDK 25** 和 **Maven**：

```bash
git clone https://github.com/shioneko404/margo-music-bot.git
cd margo-music-bot
mvn -DskipTests package
```

建置好的檔案在 `target/NextVoiceCord-<版本>-All.jar`，改名成 `NextVoiceCord.jar` 就能用。

YouTube 改版導致播不了時，可以換成更新的 `youtube-source` 快照版本再建置（版本號是 [youtube-source](https://github.com/lavalink-devs/youtube-source/commits/main) 的 commit 編號加上 `-SNAPSHOT`）：

```bash
mvn -DskipTests -Dyoutube-source.version=<commit編號>-SNAPSHOT package
```

Releases（發行版本）裡的 jar 用的是 `e41dd95f8bd134b51e75080fb28cc805fecb431a-SNAPSHOT`。

---

## 授權與致謝

- 本專案採用 **Apache License 2.0**，詳見 [LICENSE](LICENSE) 與 [NOTICE](NOTICE)。
- 原作：[NextVoiceCord](https://github.com/xx445469/NextVoiceCord)（xx445469），原始說明見 [README.upstream.md](README.upstream.md)、[README.zh-TW.md](README.zh-TW.md)。
- 播放核心來自 [JMusicBot](https://github.com/jagrosh/MusicBot)（jagrosh），經由 [arif-banai/MusicBot](https://github.com/arif-banai/MusicBot) 分支而來。
- 介面設計與翻譯參考 [Vocard](https://github.com/ChocoMeow/Vocard)（ChocoMeow）。
- 瑪格版的修改：見上方[瑪格和原版有什麼不同](#瑪格和原版有什麼不同)，程式碼中標有「瑪格本機修改」。

瑪格不是 NextVoiceCord、JMusicBot 或 Vocard 的官方版本，也沒有受到他們背書。覺得好用的話，請去幫原作者的專案按顆星星 ⭐
