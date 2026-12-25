"""완성본이 원본 Bad Apple 과 얼마나 닮았는지 채점합니다.

python score.py badapple.mp4 out.mp4

화면을 180x135 로 줄여(멀리서 본 모습) 세 가지를 잽니다.
  윤곽  : 흑/백 영역이 겹치는 비율 (흑 IoU 와 백 IoU 의 평균)
  SSIM  : 구조 유사도
  오차  : 밝기 RMSE (0~255, 낮을수록 좋음)
점수 = 100 x (윤곽 + SSIM) / 2
"""
import sys
import cv2
import numpy as np

def measure(src, out):
    """src, out: 같은 크기의 흑백 이미지"""
    x, y = (cv2.resize(i, (180, 135), interpolation=cv2.INTER_AREA).astype(np.float64) for i in (src, out))
    y = cv2.GaussianBlur(y, (0, 0), 1.0)
    ious = []
    for m, n in ((x > 127, y > 127), (x <= 127, y <= 127)):
        union = (m | n).sum()
        if union:
            ious.append((m & n).sum() / union)
    blur = lambda i: cv2.GaussianBlur(i, (11, 11), 1.5)
    mx, my = blur(x), blur(y)
    vx, vy, cov = blur(x * x) - mx * mx, blur(y * y) - my * my, blur(x * y) - mx * my
    c1, c2 = (0.01 * 255) ** 2, (0.03 * 255) ** 2
    ssim = (((2 * mx * my + c1) * (2 * cov + c2)) / ((mx * mx + my * my + c1) * (vx + vy + c2))).mean()
    iou = float(np.mean(ious))
    return {"score": 50 * (iou + max(float(ssim), 0)), "iou": iou, "ssim": float(ssim),
            "rmse": float(np.sqrt(((x - y) ** 2).mean()))}

if __name__ == "__main__":
    a, b = cv2.VideoCapture(sys.argv[1]), cv2.VideoCapture(sys.argv[2])
    total = b.get(cv2.CAP_PROP_FRAME_COUNT) / b.get(cv2.CAP_PROP_FPS)
    results = []
    for t in np.linspace(1, total - 1, 60):
        frames = []
        for v in (a, b):
            v.set(cv2.CAP_PROP_POS_MSEC, t * 1000)
            frames.append(cv2.cvtColor(v.read()[1], cv2.COLOR_BGR2GRAY))
        results.append(measure(frames[0], frames[1]))
    for key in results[0]:
        print(f"{key}: {np.mean([r[key] for r in results]):.3f}")
