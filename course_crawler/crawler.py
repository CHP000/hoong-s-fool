"""연세대학교 학사(underwood1) 편람 크롤러.

Playwright로 실제 브라우저를 띄워서
  1) 아이디/비밀번호로 로그인하고
  2) 연도/학기/구분/학과/전공을 골라 개설과목을 조회하고
  3) 각 과목의 강의계획서 내용을 가져온다.

사이트 구조(입력칸 이름, 버튼 글자 등)가 바뀌면 아래 SELECTORS 만 고치면 된다.
비밀번호는 저장하지 않고, 로그인 후 쿠키(storage_state)만 메모리에 들고 있는다.
"""

from __future__ import annotations

import json
import os
import re
from dataclasses import dataclass, field, asdict
from pathlib import Path

from playwright.sync_api import (
    Browser,
    BrowserContext,
    Page,
    TimeoutError as PWTimeout,
    sync_playwright,
)

START_URL = os.environ.get("CRAWLER_START_URL") or (
    "https://underwood1.yonsei.ac.kr/com/lgin/SsoCtr/initExtPageWork.do"
    "?link=handbStdntMobl"
)

# 사이트 화면 요소를 찾는 규칙. 동작이 안 되면 HEADLESS=0 으로 화면을 보면서 여기만 고친다.
SELECTORS = {
    # 로그인 화면
    "login_id": [
        "input#loginId", "input[name='loginId']", "input#id", "input[name='id']",
        "input#userId", "input[name='userId']", "input#username",
        "input[type='text']:visible",
    ],
    "login_pw": [
        "input#loginPasswd", "input[name='loginPasswd']", "input#password",
        "input[name='password']", "input#passwd", "input[type='password']:visible",
    ],
    "login_button": [
        "button:has-text('로그인')", "a:has-text('로그인')", "input[value='로그인']",
        "button[type='submit']", "input[type='submit']", "#loginBtn", ".btn_login",
    ],
    # 조회 화면 (라벨 글자 -> 드롭다운)
    "search_labels": {
        "year": ["연도", "년도", "학년도"],
        "semester": ["학기"],
        "category": ["구분", "과정"],
        "department": ["대학", "학과", "단과대학"],
        "major": ["전공"],
    },
    "search_button": [
        "button:has-text('조회')", "a:has-text('조회')", "input[value='조회']",
        "button:has-text('검색')", "a:has-text('검색')",
    ],
    # 결과 목록
    "result_rows": [
        "table tbody tr", ".w2grid_body tr", ".list li", "ul.lecture li",
    ],
    "syllabus_link": [
        "a:has-text('강의계획서')", "button:has-text('강의계획서')",
        "a:has-text('계획서')", "img[alt*='계획서']",
    ],
}

TIMEOUT_MS = int(os.environ.get("CRAWLER_TIMEOUT_MS", "20000"))
DEBUG_DIR = Path(os.environ.get("CRAWLER_DEBUG_DIR", "debug"))


class LoginError(Exception):
    pass


class CrawlError(Exception):
    pass


@dataclass
class Course:
    code: str = ""
    name: str = ""
    professor: str = ""
    credit: str = ""
    time: str = ""
    room: str = ""
    raw: list[str] = field(default_factory=list)
    syllabus: str = ""

    def to_dict(self) -> dict:
        return asdict(self)


# ---------------------------------------------------------------- 공통 도우미

def _launch(pw) -> Browser:
    headless = os.environ.get("HEADLESS", "1") != "0"
    kwargs = {"headless": headless}
    exe = os.environ.get("CHROMIUM_PATH")
    if exe:
        kwargs["executable_path"] = exe
    return pw.chromium.launch(**kwargs)


def _first(page: Page, candidates: list[str], timeout: int = TIMEOUT_MS):
    """후보 셀렉터 중 화면에 보이는 첫 번째 요소를 반환 (모든 frame 검사)."""
    deadline_step = 500
    waited = 0
    while waited <= timeout:
        for frame in page.frames:
            for sel in candidates:
                try:
                    loc = frame.locator(sel).first
                    if loc.count() and loc.is_visible():
                        return loc
                except Exception:
                    continue
        page.wait_for_timeout(deadline_step)
        waited += deadline_step
    return None


def _snapshot(page: Page, name: str) -> None:
    """디버깅용 스크린샷/HTML 저장."""
    try:
        DEBUG_DIR.mkdir(parents=True, exist_ok=True)
        page.screenshot(path=str(DEBUG_DIR / f"{name}.png"), full_page=True)
        (DEBUG_DIR / f"{name}.html").write_text(page.content(), encoding="utf-8")
    except Exception:
        pass


# ---------------------------------------------------------------- 로그인

def login(user_id: str, password: str) -> dict:
    """로그인에 성공하면 쿠키가 담긴 storage_state(dict)를 돌려준다."""
    if not user_id or not password:
        raise LoginError("아이디와 비밀번호를 입력해 주세요.")

    with sync_playwright() as pw:
        browser = _launch(pw)
        context = browser.new_context(locale="ko-KR")
        page = context.new_page()
        alerts: list[str] = []

        def on_dialog(dialog):
            alerts.append(dialog.message)
            dialog.accept()

        page.on("dialog", on_dialog)

        try:
            page.goto(START_URL, wait_until="domcontentloaded", timeout=TIMEOUT_MS * 2)
        except PWTimeout:
            browser.close()
            raise LoginError("학교 사이트에 접속하지 못했습니다. 잠시 후 다시 시도해 주세요.")

        id_box = _first(page, SELECTORS["login_id"])
        pw_box = _first(page, SELECTORS["login_pw"], timeout=3000)
        if not id_box or not pw_box:
            _snapshot(page, "login_page_not_found")
            browser.close()
            raise LoginError(
                "로그인 입력칸을 찾지 못했습니다. debug/login_page_not_found.png 를 보고 "
                "crawler.py 의 SELECTORS['login_id'/'login_pw'] 를 수정해 주세요."
            )

        id_box.fill(user_id)
        pw_box.fill(password)
        login_url = page.url

        button = _first(page, SELECTORS["login_button"], timeout=2000)
        if button:
            button.click()
        else:
            pw_box.press("Enter")

        # 로그인 성공 판정: 비밀번호 칸이 사라지거나 주소가 바뀌면 성공
        ok = False
        for _ in range(TIMEOUT_MS // 500):
            page.wait_for_timeout(500)
            if alerts:
                break
            still_pw = _first(page, SELECTORS["login_pw"], timeout=0)
            if page.url != login_url and not still_pw:
                ok = True
                break
        try:
            page.wait_for_load_state("networkidle", timeout=TIMEOUT_MS)
        except PWTimeout:
            pass

        if not ok:
            _snapshot(page, "login_failed")
            browser.close()
            msg = alerts[0] if alerts else "아이디 또는 비밀번호를 확인해 주세요."
            raise LoginError(f"로그인 실패: {msg}")

        state = context.storage_state()
        browser.close()
        return state


# ---------------------------------------------------------------- 과목 조회

def _select_by_label(page: Page, labels: list[str], wanted: str) -> bool:
    """라벨 글자 근처의 <select>에서 wanted 를 포함하는 옵션을 고른다."""
    if not wanted:
        return True
    for frame in page.frames:
        for label in labels:
            # <label>/<th>/<span> 등에 라벨이 있고 같은 줄/다음 칸에 select가 있는 경우
            xpath = (
                f"xpath=//*[normalize-space(text())='{label}' or "
                f"starts-with(normalize-space(text()), '{label}')]"
                "/following::select[1]"
            )
            sel = frame.locator(xpath).first
            try:
                if not sel.count():
                    continue
                options = sel.locator("option").all_inner_texts()
                match = next((o for o in options if o.strip() == wanted), None) or next(
                    (o for o in options if wanted in o), None
                )
                if match is None:
                    continue
                sel.select_option(label=match)
                page.wait_for_timeout(800)  # 하위 목록(학과→전공) 로딩 대기
                return True
            except Exception:
                continue
    return False


def _parse_row(cells: list[str]) -> Course:
    """표 한 줄을 Course로. 열 순서를 모르므로 패턴으로 추정한다."""
    cells = [c.strip() for c in cells if c and c.strip()]
    c = Course(raw=cells)
    for text in cells:
        if not c.code and re.fullmatch(r"[A-Z]{3,4}\d{4}(-\d{2}(-\d{2})?)?", text):
            c.code = text
        elif not c.time and re.search(r"[월화수목금토일]\s*\d", text):
            c.time = text
        elif not c.credit and re.fullmatch(r"\d(\.\d)?", text):
            c.credit = text
    skip = {c.code, c.time, c.credit, "강의계획서", "계획서", "보기", "조회"}
    rest = [t for t in cells if t not in skip and not t.isdigit()]
    # 보통 학정번호 다음 칸이 과목명, 그 다음이 교수명
    if rest:
        c.name = rest[0]
    if len(rest) > 1 and re.fullmatch(r"[가-힣A-Za-z ,.]{2,30}", rest[1]):
        c.professor = rest[1]
    return c


def search_courses(
    storage_state: dict,
    year: str,
    semester: str,
    category: str,
    department: str,
    major: str,
    with_syllabus: bool = True,
    max_syllabus: int = 50,
) -> list[Course]:
    """로그인된 쿠키로 편람 화면에 들어가서 과목 목록(+강의계획서)을 가져온다."""
    with sync_playwright() as pw:
        browser = _launch(pw)
        context: BrowserContext = browser.new_context(
            locale="ko-KR", storage_state=storage_state
        )
        page = context.new_page()
        page.on("dialog", lambda d: d.accept())

        # 사이트가 주고받는 JSON 응답을 기록 (화면 파싱이 안 될 때 구조 파악용)
        captured: list[dict] = []

        def on_response(resp):
            ctype = resp.headers.get("content-type", "")
            if "json" in ctype or "xml" in ctype:
                try:
                    captured.append({"url": resp.url, "body": resp.text()[:200000]})
                except Exception:
                    pass

        page.on("response", on_response)

        page.goto(START_URL, wait_until="domcontentloaded", timeout=TIMEOUT_MS * 2)
        try:
            page.wait_for_load_state("networkidle", timeout=TIMEOUT_MS)
        except PWTimeout:
            pass

        if _first(page, SELECTORS["login_pw"], timeout=1500):
            browser.close()
            raise LoginError("로그인이 만료되었습니다. 다시 로그인해 주세요.")

        labels = SELECTORS["search_labels"]
        for key, value in [
            ("year", year), ("semester", semester), ("category", category),
            ("department", department), ("major", major),
        ]:
            if not _select_by_label(page, labels[key], value):
                _snapshot(page, f"select_{key}_failed")
                browser.close()
                raise CrawlError(
                    f"'{value}' 항목을 고르지 못했습니다 ({key}). "
                    f"debug/select_{key}_failed.png 를 확인해 주세요."
                )

        btn = _first(page, SELECTORS["search_button"], timeout=3000)
        if not btn:
            _snapshot(page, "search_button_not_found")
            browser.close()
            raise CrawlError("조회 버튼을 찾지 못했습니다.")
        btn.click()
        try:
            page.wait_for_load_state("networkidle", timeout=TIMEOUT_MS)
        except PWTimeout:
            pass
        page.wait_for_timeout(1000)

        rows = None
        for frame in page.frames:
            for sel in SELECTORS["result_rows"]:
                loc = frame.locator(sel)
                if loc.count() > 0:
                    rows = loc
                    break
            if rows is not None:
                break

        _dump_debug(captured)
        if rows is None:
            _snapshot(page, "no_results")
            browser.close()
            return []

        courses: list[Course] = []
        for i in range(rows.count()):
            row = rows.nth(i)
            cells = row.locator("td").all_inner_texts() or [row.inner_text()]
            course = _parse_row(cells)
            if not course.raw:
                continue
            if with_syllabus and len(courses) < max_syllabus:
                course.syllabus = _read_syllabus(page, context, row)
            courses.append(course)

        browser.close()
        return courses


def _read_syllabus(page: Page, context: BrowserContext, row) -> str:
    """행 안의 '강의계획서' 버튼을 눌러 팝업/새 화면의 글을 읽어온다."""
    link = None
    for sel in SELECTORS["syllabus_link"]:
        loc = row.locator(sel).first
        if loc.count():
            link = loc
            break
    if link is None:
        return ""
    try:
        with context.expect_page(timeout=5000) as new_page_info:
            link.click()
        popup = new_page_info.value
        popup.wait_for_load_state("networkidle", timeout=TIMEOUT_MS)
        text = popup.inner_text("body")
        popup.close()
        return text.strip()
    except PWTimeout:
        # 팝업이 아니라 같은 화면에 레이어로 뜨는 경우
        page.wait_for_timeout(1000)
        layer = _first(page, [".w2popup_window", ".popup", ".layer", "[role='dialog']"], 2000)
        if layer:
            text = layer.inner_text()
            close = layer.locator("text=닫기").first
            if close.count():
                close.click()
            else:
                page.keyboard.press("Escape")
            return text.strip()
        return ""


def _dump_debug(captured: list[dict]) -> None:
    if os.environ.get("CRAWLER_DEBUG") != "1":
        return
    DEBUG_DIR.mkdir(parents=True, exist_ok=True)
    (DEBUG_DIR / "responses.json").write_text(
        json.dumps(captured, ensure_ascii=False, indent=2), encoding="utf-8"
    )
