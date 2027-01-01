"""產生含車牌文字的測試影片，給模擬器上的「選影片重播」測辨識流程（模擬器鏡頭沒有車牌）。

影片是直式畫面（1080x1920），以橫式影格＋旋轉 90 度資訊編碼，和手機直拿錄的影片一樣，可順便驗證轉正。
內容（7 秒）：0-1 秒空白；1-3 秒一個車牌 ABC-1234；3-4 秒空白；
4-6 秒兩個車牌：大的 XYZ-5678、小的 KLM-0001（預期只採用大的）；6-7 秒空白。
重播預期結果：讀到 ABC1234、XYZ5678。

用法（需要 Pillow 與 ffmpeg）：
    python tools/make_test_video.py <輸出.mp4>
推到模擬器（檔名要 LPSS_ 開頭才好找；推完要掃描，相片挑選器才看得到）：
    adb push <輸出.mp4> /sdcard/Movies/LPSS/LPSS_TEST_plates.mp4
    adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Movies/LPSS/LPSS_TEST_plates.mp4
"""
import subprocess
import sys
import tempfile
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

W, H, FPS, SECONDS = 1080, 1920, 30, 7


def draw_plate(d: ImageDraw.ImageDraw, x: int, y: int, text: str, font) -> None:
    l, t, r, b = d.textbbox((0, 0), text, font=font)
    pad = 30
    d.rectangle([x, y, x + r - l + 2 * pad, y + b - t + 2 * pad], fill="white", outline="black", width=8)
    d.text((x + pad - l, y + pad - t), text, fill="black", font=font)


def main(out: Path) -> None:
    big = ImageFont.load_default(size=150)
    small = ImageFont.load_default(size=70)
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        for i in range(SECONDS * FPS):
            s = i / FPS
            img = Image.new("RGB", (W, H), (90, 110, 90))
            d = ImageDraw.Draw(img)
            if 1 <= s < 3:
                draw_plate(d, 120 + int(s * 10), 700, "ABC-1234", big)
            if 4 <= s < 6:
                draw_plate(d, 100, 600, "XYZ-5678", big)
                draw_plate(d, 600, 1300, "KLM-0001", small)
            # 逆時針轉成橫式影格，播放時依旋轉資訊順時針轉 90 回直式
            img.rotate(90, expand=True).save(tmp / f"f{i:04d}.png")
        plain = tmp / "plain.mp4"
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-framerate", str(FPS), "-i", str(tmp / "f%04d.png"),
                        "-c:v", "libx264", "-pix_fmt", "yuv420p", "-b:v", "20M", str(plain)], check=True)
        # -display_rotation 是輸入選項（ffmpeg 6 起）；-90 在 Android 讀成旋轉 90 度
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-display_rotation:v", "-90", "-i", str(plain),
                        "-c", "copy", str(out)], check=True)
    print(f"已產生 {out}")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(Path(sys.argv[1]))
