"""수강편람 크롤러 웹 앱.

실행:  python app.py   →  브라우저에서 http://127.0.0.1:5000
처음 화면에서 연세포털 아이디/비밀번호로 로그인하면 과목 조회 화면으로 넘어간다.
"""

import csv
import io
import os
import secrets
import time

from flask import (
    Flask, Response, flash, redirect, render_template, request, session, url_for,
)

import crawler

app = Flask(__name__)
app.secret_key = os.environ.get("FLASK_SECRET_KEY") or secrets.token_hex(32)

# 로그인 쿠키는 서버 메모리에만 보관 (비밀번호는 저장하지 않음)
SESSIONS: dict[str, dict] = {}
SESSION_TTL = 60 * 60  # 1시간
LAST_RESULTS: dict[str, list[dict]] = {}


def _current_state():
    sid = session.get("sid")
    entry = SESSIONS.get(sid) if sid else None
    if not entry or time.time() - entry["at"] > SESSION_TTL:
        return None
    return entry


@app.route("/")
def index():
    if _current_state():
        return redirect(url_for("search"))
    return render_template("login.html")


@app.post("/login")
def do_login():
    user_id = request.form.get("user_id", "").strip()
    password = request.form.get("password", "")
    try:
        state = crawler.login(user_id, password)
    except crawler.LoginError as e:
        flash(str(e))
        return render_template("login.html", user_id=user_id), 401
    finally:
        password = None  # noqa: F841  (비밀번호를 더 들고 있지 않음)

    sid = secrets.token_urlsafe(24)
    SESSIONS[sid] = {"state": state, "user": user_id, "at": time.time()}
    session["sid"] = sid
    return redirect(url_for("search"))


@app.get("/logout")
def logout():
    sid = session.pop("sid", None)
    SESSIONS.pop(sid, None)
    LAST_RESULTS.pop(sid, None)
    return redirect(url_for("index"))


@app.route("/search", methods=["GET", "POST"])
def search():
    entry = _current_state()
    if not entry:
        flash("로그인이 필요합니다.")
        return redirect(url_for("index"))

    form = {
        "year": request.form.get("year", str(time.localtime().tm_year)),
        "semester": request.form.get("semester", "1학기"),
        "category": request.form.get("category", "학부"),
        "department": request.form.get("department", ""),
        "major": request.form.get("major", ""),
        "with_syllabus": request.form.get("with_syllabus", "on" if request.method == "GET" else ""),
    }
    courses = None
    if request.method == "POST":
        try:
            result = crawler.search_courses(
                entry["state"], form["year"], form["semester"], form["category"],
                form["department"], form["major"],
                with_syllabus=bool(form["with_syllabus"]),
            )
            courses = [c.to_dict() for c in result]
            LAST_RESULTS[session["sid"]] = courses
        except crawler.LoginError as e:
            logout()
            flash(str(e))
            return redirect(url_for("index"))
        except crawler.CrawlError as e:
            flash(str(e))
    return render_template("search.html", user=entry["user"], form=form, courses=courses)


@app.get("/download.csv")
def download():
    courses = LAST_RESULTS.get(session.get("sid"), [])
    buf = io.StringIO()
    w = csv.writer(buf)
    w.writerow(["학정번호", "과목명", "교수", "학점", "시간", "강의실", "원본", "강의계획서"])
    for c in courses:
        w.writerow([c["code"], c["name"], c["professor"], c["credit"], c["time"],
                    c["room"], " | ".join(c["raw"]), c["syllabus"]])
    return Response("﻿" + buf.getvalue(), mimetype="text/csv",
                    headers={"Content-Disposition": "attachment; filename=courses.csv"})


if __name__ == "__main__":
    app.run(host="127.0.0.1", port=int(os.environ.get("PORT", 5000)), debug=False)
