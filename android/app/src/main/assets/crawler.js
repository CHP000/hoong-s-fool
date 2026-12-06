/* 학교 사이트 페이지 안에서 실행되는 도우미 함수들.
 * 앱(MainActivity.java)이 페이지가 열릴 때마다 넣고, window.__cc.함수() 로 부른다.
 * 사이트 구조가 바뀌면 아래 SEL 만 고치면 된다. */
(function () {
  if (window.__cc) return;

  var SEL = {
    loginId: ["#loginId", "input[name=loginId]", "#id", "input[name=id]", "#userId",
              "input[name=userId]", "#username", "input[name=username]"],
    loginPw: ["#loginPasswd", "input[name=loginPasswd]", "#password", "input[name=password]",
              "#passwd", "input[name=passwd]", "input[type=password]"],
    loginBtnText: ["로그인", "Login", "LOGIN"],
    logoutText: ["로그아웃", "Logout", "LOGOUT"],
    // 포털에서 수강편람 메뉴 찾기
    handbookText: ["수강편람", "학부수강편람", "편람"],
    menuOpenText: ["전체메뉴", "전체 메뉴", "메뉴", "MENU", "Menu"],
    menuOpenSel: [".btn_allmenu", ".allmenu", ".btn-allmenu", ".btn_menu", ".hamburger",
                  "button[aria-label*='메뉴']", "a[title*='메뉴']", "button[title*='메뉴']"],
    searchBtnText: ["조회", "검색"],
    syllabusText: ["강의계획서", "계획서", "Syllabus"],
    popup: [".w2popup_window", "[role=dialog]", ".popup", ".layer_pop", ".layerPop", ".modal"],
    closeText: ["닫기", "Close", "X", "×"]
  };

  function docs() {
    var out = [document];
    for (var i = 0; i < out.length; i++) {
      var fr = out[i].querySelectorAll("iframe,frame");
      for (var j = 0; j < fr.length; j++) {
        try { if (fr[j].contentDocument) out.push(fr[j].contentDocument); } catch (e) {}
      }
    }
    return out;
  }

  function visible(el) {
    if (!el || !el.getBoundingClientRect) return false;
    var r = el.getBoundingClientRect();
    var s = el.ownerDocument.defaultView.getComputedStyle(el);
    return r.width > 0 && r.height > 0 && s.visibility !== "hidden" && s.display !== "none";
  }

  function first(sels, root) {
    var ds = root ? [root] : docs();
    for (var i = 0; i < sels.length; i++)
      for (var k = 0; k < ds.length; k++) {
        var els = ds[k].querySelectorAll(sels[i]);
        for (var j = 0; j < els.length; j++) if (visible(els[j])) return els[j];
      }
    return null;
  }

  function textOf(el) {
    return ((el.innerText || el.value || el.getAttribute("alt") || el.getAttribute("title") || "") + "")
      .replace(/\s+/g, " ").trim();
  }

  // 글자가 texts 중 하나와 같은(또는 거의 같은) 클릭 가능한 요소
  function byText(texts, root, loose) {
    // 진짜 버튼/링크를 먼저 찾고, 없을 때만 span/div 같은 글자 요소를 본다
    return byTextIn("button,a,input[type=button],input[type=submit],input[type=image],img", texts, root, loose) ||
           byTextIn("span,div,li,td", texts, root, loose);
  }

  function byTextIn(tags, texts, root, loose) {
    var ds = root ? [root] : docs();
    for (var t = 0; t < texts.length; t++)
      for (var k = 0; k < ds.length; k++) {
        var els = ds[k].querySelectorAll(tags);
        for (var j = 0; j < els.length; j++) {
          var el = els[j], s = textOf(el);
          if (!s) continue;
          var hit = s === texts[t] || (loose && s.indexOf(texts[t]) >= 0 && s.length <= texts[t].length + 6);
          if (hit && (visible(el) || el.tagName === "IMG")) return el;
        }
      }
    return null;
  }

  function setValue(el, v) {
    var w = el.ownerDocument.defaultView;
    var proto = el.tagName === "SELECT" ? w.HTMLSelectElement.prototype : w.HTMLInputElement.prototype;
    Object.getOwnPropertyDescriptor(proto, "value").set.call(el, v);
    ["input", "change", "blur"].forEach(function (t) {
      el.dispatchEvent(new w.Event(t, { bubbles: true }));
    });
  }

  function click(el) {
    if (el.tagName === "IMG" && el.closest("a")) el = el.closest("a");
    el.scrollIntoView({ block: "center" });
    ["mousedown", "mouseup"].forEach(function (t) {
      el.dispatchEvent(new MouseEvent(t, { bubbles: true }));
    });
    el.click();
  }

  function labelFor(el) {
    var d = el.ownerDocument;
    if (el.id) {
      var l = d.querySelector("label[for='" + el.id + "']");
      if (l && textOf(l)) return textOf(l);
    }
    if (el.getAttribute("aria-label")) return el.getAttribute("aria-label");
    if (el.title) return el.title;
    var td = el.closest("td");
    if (td && td.previousElementSibling && textOf(td.previousElementSibling))
      return textOf(td.previousElementSibling);
    var node = el;
    for (var up = 0; up < 4 && node; up++) {
      var p = node.previousElementSibling;
      while (p) {
        var s = textOf(p);
        if (s && s.length <= 20) return s;
        p = p.previousElementSibling;
      }
      node = node.parentElement;
    }
    return el.name || el.id || "선택";
  }

  window.__cc = {
    // 로그인 여부는 '증거'가 있을 때만 true: 조회 드롭다운이 2개 이상 보이거나 로그아웃 버튼이 보임
    loginState: function () {
      var hasPw = !!first(SEL.loginPw);
      var selects = 0, ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var ss = ds[k].querySelectorAll("select");
        for (var i = 0; i < ss.length; i++) if (visible(ss[i])) selects++;
      }
      var logout = !!byText(SEL.logoutText, null, true);
      return JSON.stringify({
        hasPw: hasPw,
        loggedIn: !hasPw && (selects >= 2 || logout),
        hasLoginLink: !hasPw && !!byText(SEL.loginBtnText, null, false),
        frames: document.querySelectorAll("iframe,frame").length,
        host: location.hostname,
        url: location.href
      });
    },

    // 수강편람 화면인지(드롭다운 수) + 다른 도메인 iframe(직접 열어야 읽을 수 있음) 목록
    handbookState: function () {
      var selects = 0, ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var ss = ds[k].querySelectorAll("select");
        for (var i = 0; i < ss.length; i++) if (visible(ss[i])) selects++;
      }
      var foreign = [];
      var vw = window.innerWidth || 1;
      for (var k2 = 0; k2 < ds.length; k2++) {
        var fr = ds[k2].querySelectorAll("iframe,frame");
        for (var j = 0; j < fr.length; j++) {
          var ok = false;
          try { ok = !!fr[j].contentDocument; } catch (e) {}
          if (ok || !fr[j].src || fr[j].src.indexOf("http") !== 0) continue;
          var r = fr[j].getBoundingClientRect();
          if (r.width >= vw * 0.5 && r.height >= 150) foreign.push(fr[j].src);
        }
      }
      return JSON.stringify({ selects: selects, foreign: foreign, url: location.href });
    },

    // 포털에서 '수강편람' 메뉴 클릭. 보이는 것이 없으면 숨은 메뉴 항목이라도 누른다
    openHandbook: function () {
      var el = byText(SEL.handbookText, null, false) || byText(SEL.handbookText, null, true);
      if (!el) {
        var groups = ["a,button", "li,span,div"];   // 링크/버튼을 먼저 찾는다
        outer: for (var g = 0; g < groups.length; g++)
        for (var t = 0; t < SEL.handbookText.length; t++) {
          var ds = docs();
          for (var k = 0; k < ds.length; k++) {
            var els = ds[k].querySelectorAll(groups[g]);
            for (var i = 0; i < els.length; i++)
              if ((els[i].textContent || "").replace(/\s+/g, " ").trim() === SEL.handbookText[t]) { el = els[i]; break outer; }
          }
        }
      }
      if (!el) return "missing";
      if (el.tagName !== "A" && el.closest("a")) el = el.closest("a");
      click(el);
      return "ok:" + (el.getAttribute("href") || "");
    },

    openMenu: function () {
      var b = first(SEL.menuOpenSel) || byText(SEL.menuOpenText, null, false);
      if (!b) return "missing";
      click(b);
      return "ok";
    },

    // 첫 화면에 로그인 칸 대신 '로그인' 버튼/링크만 있을 때 누른다
    clickLoginLink: function () {
      var b = byText(SEL.loginBtnText, null, false);
      if (!b) return "missing";
      click(b);
      return "ok";
    },

    doLogin: function (id, pw) {
      var pwBox = first(SEL.loginPw);
      if (!pwBox) return "no-form";
      var idBox = first(SEL.loginId);
      if (!idBox) {
        var scope = pwBox.form || pwBox.ownerDocument;
        idBox = first(["input[type=text]", "input[type=email]", "input[type=tel]", "input:not([type])"], scope);
      }
      if (!idBox) return "no-id";
      setValue(idBox, id);
      setValue(pwBox, pw);
      var btn = byText(SEL.loginBtnText, null, true) ||
                first(["button[type=submit]", "input[type=submit]", "#loginBtn", ".btn_login"]);
      if (btn) click(btn);
      else if (pwBox.form) pwBox.form.submit();
      else pwBox.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", keyCode: 13, bubbles: true }));
      return "submitted";
    },

    // 화면의 드롭다운(<select>)과 그 선택지를 읽는다
    readForm: function () {
      var out = [], n = 0, ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var sels = ds[k].querySelectorAll("select");
        for (var i = 0; i < sels.length; i++) {
          var s = sels[i];
          if (!visible(s) && !visible(s.parentElement)) continue;
          var id = "cc" + (n++);
          s.setAttribute("data-cc-id", id);
          var opts = [];
          for (var j = 0; j < s.options.length; j++)
            opts.push({ v: s.options[j].value, t: s.options[j].text.trim() });
          out.push({ id: id, label: labelFor(s), options: opts, selected: s.selectedIndex });
        }
      }
      return JSON.stringify(out);
    },

    setSelect: function (id, value) {
      var ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var s = ds[k].querySelector("select[data-cc-id='" + id + "']");
        if (s) { setValue(s, value); return "ok"; }
      }
      return "missing";
    },

    clickSearch: function () {
      var b = byText(SEL.searchBtnText, null, true);
      if (!b) return "missing";
      click(b);
      return "ok";
    },

    // 화면에서 가장 큰 표를 찾아 행/열 글자를 읽는다
    scrape: function () {
      var best = null, bestRows = [], ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var tables = ds[k].querySelectorAll("table");
        for (var i = 0; i < tables.length; i++) {
          var rows = [].filter.call(tables[i].querySelectorAll("tr"), function (tr) {
            return tr.querySelectorAll("td").length >= 3 && textOf(tr);
          });
          if (rows.length > bestRows.length) { best = tables[i]; bestRows = rows; }
        }
      }
      if (!best) return JSON.stringify({ headers: [], rows: [] });

      var headers = [].map.call(best.querySelectorAll("th"), textOf);
      if (!headers.length) {
        // 헤더가 다른 표(WebSquare 그리드)에 따로 있는 경우
        var holder = best.parentElement;
        for (var up = 0; up < 4 && holder && !headers.length; up++) {
          headers = [].map.call(holder.querySelectorAll("th"), textOf);
          holder = holder.parentElement;
        }
      }
      var rows = bestRows.map(function (tr, idx) {
        tr.setAttribute("data-cc-row", idx);
        var cells = [].map.call(tr.querySelectorAll("td"), textOf);
        return { cells: cells, syl: !!byText(SEL.syllabusText, tr, true) };
      });
      return JSON.stringify({ headers: headers, rows: rows });
    },

    clickSyllabus: function (idx) {
      var ds = docs();
      for (var k = 0; k < ds.length; k++) {
        var tr = ds[k].querySelector("[data-cc-row='" + idx + "']");
        if (!tr) continue;
        var el = byText(SEL.syllabusText, tr, true);
        if (!el) return "missing";
        click(el);
        return "ok";
      }
      return "no-row";
    },

    // 같은 화면에 레이어 팝업으로 뜬 강의계획서 글자를 읽고 닫는다
    popupText: function () {
      var p = first(SEL.popup);
      if (!p) return "";
      var t = p.innerText.trim();
      var c = byText(SEL.closeText, p, false) || first([".w2window_close", ".btn_close", ".close"], p);
      if (c) click(c);
      return t;
    },

    bodyText: function () {
      return document.body ? document.body.innerText.trim() : "";
    }
  };
})();
