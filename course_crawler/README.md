# 수강편람 크롤러 (연세대 underwood1)

로그인한 뒤 연도·학기·구분·학과·전공을 고르면 개설과목, 수업 시간, 강의계획서를 가져와 보여주고 CSV로 저장할 수 있게 해 주는 웹 앱입니다.

## 설치 & 실행

```bash
cd course_crawler
python -m venv .venv && source .venv/bin/activate   # Windows: .venv\Scripts\activate
pip install -r requirements.txt
playwright install chromium
python app.py
```

브라우저에서 http://127.0.0.1:5000 을 엽니다.

1. 첫 화면에서 연세포털 **아이디/비밀번호**로 로그인합니다. (10~20초 걸립니다)
2. 연도, 학기, 구분, 대학/학과, 전공을 사이트 드롭다운에 **보이는 글자 그대로** 입력하고 조회합니다.
3. 결과 표에서 강의계획서를 펼쳐 보거나 CSV로 내려받습니다.

비밀번호는 저장하지 않습니다. 로그인 쿠키만 서버 메모리에 1시간 동안 보관합니다.

## 동작이 안 될 때 (사이트 구조에 맞추기)

학교 사이트의 화면 구조(입력칸 id, 버튼 글자 등)는 바뀔 수 있습니다. 화면 요소를 찾는 규칙은 모두
`crawler.py` 맨 위의 `SELECTORS` 에 모여 있으니 그 부분만 고치면 됩니다.

| 환경변수 | 설명 |
| --- | --- |
| `HEADLESS=0` | 브라우저 창을 띄워 크롤러가 하는 일을 눈으로 확인 |
| `CRAWLER_DEBUG=1` | 사이트가 주고받은 JSON/XML 응답을 `debug/responses.json` 에 저장 |
| `CRAWLER_TIMEOUT_MS` | 대기 시간(기본 20000) |
| `CHROMIUM_PATH` | 직접 설치한 크롬/크로미움 경로 사용 |

실패하면 `debug/` 폴더에 그 순간의 스크린샷(`.png`)과 HTML이 저장됩니다.
