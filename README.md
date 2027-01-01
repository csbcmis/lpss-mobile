# LPSS 停車場盤查 App

Android App：拿著手機在停車場走，鏡頭讀到車牌就查手機上的車證資料，顯示有車證、車證過期或查無車證。沒有網路也能用，資料在連得到後端時下載，加密存在手機。

辨識全部在手機上做：先找車牌（YOLO），再讀字（PaddleOCR），以 ONNX Runtime 執行。

## 授權

**AGPL-3.0**（見 `LICENSE`）。車牌偵測模型以 Ultralytics YOLO 訓練，因此整個 App 與模型都以 AGPL-3.0 授權。
第三方的模型、資料集與程式庫見 `THIRD_PARTY_NOTICES.md`，散布 App 或模型時要一併附上。

固定式攝影機使用的感知層在 [lpss-perception](https://github.com/csbcmis/lpss-perception)。

後端是另一個獨立的程式，不在這個 repo：它不含這裡的程式與模型，只透過 HTTP（JSON）提供登入名單與車證資料。

## 建置

需要 JDK 17 以上與 Android SDK；手機要 Android 10 以上。

1. 從 [Releases](https://github.com/csbcmis/lpss-mobile/releases) 下載兩個模型，放到 `app/src/main/assets/models/`。缺檔仍建置得過，但執行時會顯示「辨識功能無法啟動」：
   - `plate-tlprr-v7.onnx`：車牌偵測。自行訓練時，從 Ultralytics 的權重轉出：`YOLO('best.pt').export(format='onnx', imgsz=416, opset=17)`
   - `ocr-recognition-mil20261111.onnx`：車牌讀字
2. 在 `local.properties` 填後端設定。都不填也能建置，Debug 版會改用假名單：

   | 鍵 | 內容 |
   |---|---|
   | `lpss.apiUrl` | 後端網址 |
   | `lpss.idpUrl` | 身分驗證伺服器（OAuth 2.0 client credentials）網址 |
   | `lpss.idpClientId`、`lpss.idpClientSecret` | 這個 App 專用的 client |
   | `lpss.certSha256` | 接受的伺服器憑證 SHA-256 指紋，逗號分隔；手機不信任伺服器憑證的 CA 時才需要 |
   | `lpss.loginAccount`、`lpss.loginPassword` | 沒有 NFC 的手機共用的登入帳密；不填就只能刷卡 |

   **這些值會寫進 APK，拿到 APK 的人解得出來**：client 只給讀取的權限，登入帳密不要和其他系統共用，填了正式密鑰的 APK 不要公開。
3. 建置與測試：

   ```
   ./gradlew assembleDebug
   ./gradlew testDebugUnitTest
   ```

沒有車牌可拍時，用 `python tools/make_test_video.py <輸出.mp4>` 產生測試影片，在 Debug 版的「實測數據」頁選影片重播。
