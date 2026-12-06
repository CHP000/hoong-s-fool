package kr.hoong.coursecrawler;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JsResult;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 연세대 학사 편람 크롤러.
 *
 * 화면 뒤에 웹뷰(앱 속 브라우저)를 두고 학교 사이트를 실제로 연다.
 *  1) 앱 로그인 화면에서 받은 아이디/비밀번호를 사이트 로그인 칸에 넣고 로그인
 *  2) 사이트의 드롭다운(연도/학기/구분/학과/전공)을 읽어 앱 화면에 보여주고, 고르면 사이트에도 반영
 *  3) 조회 → 결과 표를 읽어 과목 목록으로 보여줌, 과목을 누르면 강의계획서
 * 자동이 안 되면 '사이트 화면 보기'로 직접 조작한 뒤 '결과 가져오기'를 누르면 된다.
 */
public class MainActivity extends Activity {

    /** 통합로그인 주소 (포털에서 로그인 버튼을 못 찾았을 때 직접 연다) */
    static final String LOGIN_URL = "https://infra.yonsei.ac.kr/sso/PmSSOService";
    static final String LOGIN_HOST = "infra.yonsei.ac.kr";
    /** 포털 메인. 여기서 '로그인'을 눌러 통합로그인으로 들어가고, 로그인 후 여기서 수강편람 메뉴를 연다 */
    static final String PORTAL_URL = "https://portal.yonsei.ac.kr/ui/index.html";
    /** 포털 메뉴를 못 찾았을 때 마지막으로 시도하는 학사 편람 주소 */
    static final String HANDBOOK_FALLBACK_URL =
            "https://underwood1.yonsei.ac.kr/com/lgin/SsoCtr/initExtPageWork.do?link=handbStdntMobl";
    static final long HANDBOOK_TIMEOUT_MS = 45000;
    static final int BLUE = 0xFF003876;
    static final long SETTLE_MS = 1800;      // 마지막 페이지 로딩 후 이만큼 조용하면 '다 열렸다'고 본다
    static final long LOGIN_TIMEOUT_MS = 30000;

    enum Stage { CHECKING, LOGIN_FORM, LOGGING_IN, OPENING_HANDBOOK, READY }

    final Handler ui = new Handler(Looper.getMainLooper());
    String helperJs;
    WebView web;
    View appLayer;
    Button toggleBtn;
    LinearLayout loginPanel, searchPanel, formBox, resultBox;
    EditText idInput, pwInput;
    CheckBox saveId;
    TextView loginStatus, searchStatus, userLabel;
    ProgressBar busy;
    Button loginBtn;

    Stage stage = Stage.CHECKING;
    String pendingId, pendingPw;
    boolean submitted;
    long submittedAt;
    int loginLinkClicks;
    boolean openedLoginUrl;
    boolean manualCheck;
    boolean manualMode;        // 사용자가 사이트 화면에서 직접 로그인하는 중
    boolean twoStepPrompted;   // 2단계 인증 완료를 사용자에게 요청했음
    int loginToken;
    String lastAlert;
    long loginStartedAt;
    Runnable settleTask;
    Runnable afterSettle;            // 페이지가 다 열리면 한 번 실행할 일
    boolean rebuildingForm;

    JSONArray headers = new JSONArray();
    final List<Course> courses = new ArrayList<>();

    static class Course {
        List<String> cells = new ArrayList<>();
        boolean hasSyllabus;
        String syllabus = "";
    }

    // ------------------------------------------------------------------ 화면 구성

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        helperJs = readAsset("crawler.js");

        FrameLayout root = new FrameLayout(this);
        root.setFitsSystemWindows(true);

        web = new WebView(this);
        setupWebView(web);
        setWebInputEnabled(false);   // 앱 화면이 떠 있는 동안 숨은 사이트가 키보드 입력을 가로채지 않게
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.WHITE);
        scroll.setFillViewport(true);
        LinearLayout col = vbox();
        col.setPadding(dp(20), dp(24), dp(20), dp(96));
        scroll.addView(col);
        appLayer = scroll;
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        TextView title = text("연세 수강편람", 24, true);
        title.setTextColor(BLUE);
        col.addView(title);
        busy = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        busy.setIndeterminate(true);
        busy.setVisibility(View.GONE);
        col.addView(busy, new LinearLayout.LayoutParams(-1, dp(12)));

        buildLoginPanel(col);
        buildSearchPanel(col);

        toggleBtn = button("사이트 화면 보기");
        toggleBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { setSiteVisible(appLayer.getVisibility() == View.VISIBLE); }
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        lp.setMargins(dp(16), dp(16), dp(16), dp(16));
        root.addView(toggleBtn, lp);

        setContentView(root);
        showStage(Stage.CHECKING);
        web.loadUrl(PORTAL_URL);   // 저장된 쿠키로 이미 로그인돼 있는지부터 확인
    }

    void buildLoginPanel(LinearLayout parent) {
        loginPanel = vbox();
        parent.addView(loginPanel);
        loginPanel.addView(spacer(16));
        loginPanel.addView(text("연세포털 아이디와 비밀번호로 로그인하세요.\n비밀번호는 휴대폰에 저장되지 않습니다.", 14, false));
        loginPanel.addView(spacer(16));

        SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        idInput = input("아이디 (학번)", InputType.TYPE_CLASS_TEXT);
        idInput.setText(prefs.getString("id", ""));
        loginPanel.addView(idInput);
        pwInput = input("비밀번호", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pwInput.setImeOptions(EditorInfo.IME_ACTION_DONE);   // 완료 = 키보드만 닫힘. 로그인은 버튼으로만
        loginPanel.addView(pwInput);
        saveId = new CheckBox(this);
        saveId.setText("아이디 저장");
        saveId.setChecked(prefs.getBoolean("saveId", true));
        loginPanel.addView(saveId);

        loginBtn = button("로그인");
        loginBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startLogin(); }
        });
        loginPanel.addView(loginBtn, new LinearLayout.LayoutParams(-1, dp(52)));

        // 2단계 인증 등으로 자동 로그인이 안 될 때: 사이트 화면을 열어 직접 로그인
        Button manual = flatButton("사이트에서 직접 로그인하기 (2단계 인증 등)");
        manual.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startManualLogin(); }
        });
        loginPanel.addView(manual, new LinearLayout.LayoutParams(-1, dp(48)));

        loginStatus = text("", 14, false);
        loginStatus.setPadding(0, dp(12), 0, 0);
        loginPanel.addView(loginStatus);
    }

    void buildSearchPanel(LinearLayout parent) {
        searchPanel = vbox();
        parent.addView(searchPanel);

        LinearLayout top = hbox();
        userLabel = text("", 14, false);
        top.addView(userLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Button logout = flatButton("로그아웃");
        logout.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { logout(); }
        });
        top.addView(logout);
        searchPanel.addView(top);

        searchPanel.addView(section("조회 조건"));
        formBox = vbox();
        searchPanel.addView(formBox);

        LinearLayout btns = hbox();
        Button search = button("조회");
        search.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { runSearch(); }
        });
        btns.addView(search, new LinearLayout.LayoutParams(0, dp(52), 1));
        btns.addView(spacerW(8));
        Button reload = flatButton("조건 새로고침");
        reload.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { loadForm(); }
        });
        btns.addView(reload, new LinearLayout.LayoutParams(0, dp(52), 1));
        searchPanel.addView(btns);

        Button grab = flatButton("지금 사이트 화면의 결과 가져오기");
        grab.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { scrapeResults(0); }
        });
        searchPanel.addView(grab, new LinearLayout.LayoutParams(-1, dp(48)));

        searchStatus = text("", 14, false);
        searchStatus.setPadding(0, dp(8), 0, 0);
        searchPanel.addView(searchStatus);

        LinearLayout actions = hbox();
        Button all = flatButton("강의계획서 모두 받기");
        all.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { fetchAllSyllabi(0); }
        });
        actions.addView(all, new LinearLayout.LayoutParams(0, dp(48), 1));
        Button csv = flatButton("CSV 저장");
        csv.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { saveCsv(); }
        });
        actions.addView(csv, new LinearLayout.LayoutParams(0, dp(48), 1));
        searchPanel.addView(actions);

        resultBox = vbox();
        searchPanel.addView(resultBox);
    }

    void showStage(Stage s) {
        stage = s;
        boolean inside = s == Stage.READY || s == Stage.OPENING_HANDBOOK;
        loginPanel.setVisibility(inside ? View.GONE : View.VISIBLE);
        searchPanel.setVisibility(inside ? View.VISIBLE : View.GONE);
        boolean working = s == Stage.CHECKING || s == Stage.LOGGING_IN || s == Stage.OPENING_HANDBOOK;
        busy.setVisibility(working ? View.VISIBLE : View.GONE);
        loginBtn.setEnabled(!working);
        if (s == Stage.CHECKING) loginStatus.setText("학교 사이트에 접속하는 중…");
    }

    void setSiteVisible(boolean show) {
        appLayer.setVisibility(show ? View.GONE : View.VISIBLE);
        toggleBtn.setText(show ? "앱 화면으로" : "사이트 화면 보기");
        setWebInputEnabled(show);
        if (show) return;
        if (stage == Stage.READY) {
            loadForm();     // 사이트 화면에서 직접 수강편람을 열었을 수 있으니 다시 읽는다
        } else if (stage == Stage.OPENING_HANDBOOK) {
            stepHandbook();
        } else if (stage == Stage.LOGIN_FORM) {
            // 사이트 화면에서 직접 로그인했을 수 있으니 다시 확인
            manualCheck = true;
            showStage(Stage.CHECKING);
            checkLogin();
        }
    }

    void setWebInputEnabled(boolean on) {
        web.setFocusable(on);
        web.setFocusableInTouchMode(on);
        web.setDescendantFocusability(on ? ViewGroup.FOCUS_AFTER_DESCENDANTS : ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        if (!on) {
            web.clearFocus();
            web.evaluateJavascript("try{document.activeElement&&document.activeElement.blur()}catch(e){}", null);
        }
    }

    // ------------------------------------------------------------------ 웹뷰

    void setupWebView(final WebView w) {
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);

        w.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return false; }
            @Override public void onPageFinished(WebView v, String url) {
                v.evaluateJavascript(helperJs, null);
                onPageLoaded();
            }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onJsAlert(WebView v, String url, String msg, JsResult r) {
                lastAlert = msg;
                toast(msg);
                r.confirm();
                return true;
            }
            @Override public boolean onJsConfirm(WebView v, String url, String msg, JsResult r) {
                r.confirm();
                return true;
            }
            @Override public boolean onCreateWindow(WebView v, boolean dialog, boolean user, android.os.Message msg) {
                if (popupCb != null) openPopupWindow(msg);   // 새 창으로 뜨는 강의계획서
                else openInMainWindow(msg);                  // 그 밖의 새 창(수강편람 등)은 앱 화면 안에서 연다
                return true;
            }
        });
    }

    /** 페이지가 하나 열릴 때마다 호출. 리다이렉트가 이어지므로 잠잠해질 때까지 기다린다. */
    void onPageLoaded() {
        if (settleTask != null) ui.removeCallbacks(settleTask);
        settleTask = new Runnable() { public void run() { onSettled(); } };
        ui.postDelayed(settleTask, SETTLE_MS);
    }

    void onSettled() {
        if (afterSettle != null) {
            Runnable r = afterSettle;
            afterSettle = null;
            r.run();
            return;
        }
        if (stage == Stage.CHECKING || stage == Stage.LOGGING_IN) checkLogin();
        else if (stage == Stage.OPENING_HANDBOOK) stepHandbook();
    }

    /** helper(crawler.js)를 넣은 뒤 window.__cc.<call> 을 실행하고 결과 문자열을 돌려준다. */
    void js(String call, final ValueCallback<String> cb) {
        String script = helperJs + "\n;(function(){try{return window.__cc." + call
                + ";}catch(e){return 'ERR:'+e;}})();";
        web.evaluateJavascript(script, new ValueCallback<String>() {
            public void onReceiveValue(String raw) {
                String v = "";
                try {
                    Object o = new JSONTokener(raw).nextValue();
                    if (o instanceof String) v = (String) o;
                } catch (Exception ignored) { }
                if (cb != null) cb.onReceiveValue(v);
            }
        });
    }

    static String q(String s) { return JSONObject.quote(s); }

    // ------------------------------------------------------------------ 로그인

    void startLogin() {
        String id = idInput.getText().toString().trim();
        String pw = pwInput.getText().toString();
        if (id.isEmpty() || pw.isEmpty()) { loginStatus.setText("아이디와 비밀번호를 입력해 주세요."); return; }
        hideKeyboard();
        SharedPreferences.Editor e = getPreferences(MODE_PRIVATE).edit();
        e.putBoolean("saveId", saveId.isChecked()).putString("id", saveId.isChecked() ? id : "").apply();

        pendingId = id;
        pendingPw = pw;
        beginLogin(false);
        showStage(Stage.LOGGING_IN);
        loginStatus.setText("포털에서 로그인 페이지로 들어가는 중…");
        web.loadUrl(PORTAL_URL);   // 메인 페이지 → '로그인' 버튼 → 통합로그인 순서로 들어간다
    }

    /** 사용자가 사이트 화면에서 직접 로그인(2단계 인증 포함). 앱은 완료만 감지한다. */
    void startManualLogin() {
        if (saveId.isChecked() && !idInput.getText().toString().trim().isEmpty()) {
            getPreferences(MODE_PRIVATE).edit()
                    .putString("id", idInput.getText().toString().trim()).apply();
        }
        pendingId = idInput.getText().toString().trim();
        pendingPw = null;
        hideKeyboard();
        beginLogin(true);
        showStage(Stage.LOGGING_IN);
        searchStatus.setText("");
        web.loadUrl(PORTAL_URL);
        toast("사이트에서 직접 로그인해 주세요. 로그인되면 자동으로 다음 화면으로 넘어갑니다.");
        setSiteVisible(true);    // 사이트 화면을 띄워 직접 로그인
    }

    void beginLogin(boolean manual) {
        submitted = false;
        loginLinkClicks = 0;
        openedLoginUrl = false;
        manualMode = manual;
        twoStepPrompted = false;
        final int token = ++loginToken;
        lastAlert = null;
        loginStartedAt = System.currentTimeMillis();
        ui.postDelayed(new Runnable() { public void run() { if (token == loginToken) loginTimeoutCheck(); } }, LOGIN_TIMEOUT_MS);
    }

    void checkLogin() {
        final Stage at = stage;
        js("loginState()", new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                if (stage != at) return;
                JSONObject st;
                try { st = new JSONObject(v); } catch (Exception e) { st = new JSONObject(); }
                boolean hasPw = st.optBoolean("hasPw");
                boolean loggedIn = st.optBoolean("loggedIn");
                boolean hasLoginLink = st.optBoolean("hasLoginLink");
                String host = st.optString("host");
                String url = st.optString("url");
                // 로그인 페이지(infra)를 벗어나 메인화면으로 넘어갔는지
                boolean leftLoginPage = !hasPw && !host.isEmpty() && !host.equals(LOGIN_HOST)
                        && !url.toLowerCase(Locale.ROOT).contains("sso");

                if (stage == Stage.CHECKING) {
                    // 확실한 증거(조회 화면/로그아웃 버튼)가 있을 때만 로그인된 것으로 본다
                    boolean manual = manualCheck;
                    manualCheck = false;
                    if (loggedIn || (manual && leftLoginPage)) onLoggedIn();
                    else { showStage(Stage.LOGIN_FORM); loginStatus.setText(""); }
                    return;
                }

                // LOGGING_IN
                if (loggedIn || ((submitted || manualMode) && leftLoginPage)) { onLoggedIn(); return; }

                // 사용자가 직접 로그인하는 중에는 자동 입력하지 않고 완료만 기다린다
                if (manualMode) { recheckSoon(); return; }

                if (hasPw && !submitted) {
                    loginStatus.setText("로그인하는 중… (10~20초 걸릴 수 있어요)");
                    submitted = true;
                    submittedAt = System.currentTimeMillis();
                    lastAlert = null;
                    js("doLogin(" + q(pendingId) + "," + q(pendingPw) + ")", new ValueCallback<String>() {
                        public void onReceiveValue(String r) {
                            if (!"submitted".equals(r)) loginFailed("로그인 입력칸을 찾지 못했어요. '사이트에서 직접 로그인하기'로 해 보세요. (" + r + ")");
                            else recheckSoon();   // 화면 이동 없이 처리되는 로그인도 다시 확인
                        }
                    });
                    return;
                }
                if (submitted && lastAlert != null) { loginFailed(lastAlert); return; }
                // 비밀번호는 넘어갔는데(=칸이 사라짐) 로그인은 안 됐고 로그인 페이지에 머묾 → 2단계 인증 화면으로 보고 직접 완료를 요청
                if (submitted && !hasPw && !twoStepPrompted
                        && System.currentTimeMillis() - submittedAt > 3500) {
                    twoStepPrompted = true;
                    manualMode = true;
                    loginStatus.setText("본인 확인(2단계 인증)이 필요해요.");
                    searchStatus.setText("");
                    toast("본인 확인을 완료해 주세요. 끝나면 자동으로 넘어갑니다.");
                    setSiteVisible(true);
                    recheckSoon();
                    return;
                }
                if (hasPw && submitted && System.currentTimeMillis() - submittedAt > 8000) {
                    loginFailed("아이디 또는 비밀번호를 확인해 주세요.");
                    return;
                }
                if (!hasPw && !submitted) {
                    long waited = System.currentTimeMillis() - loginStartedAt;
                    if (hasLoginLink && loginLinkClicks < 2
                            && (loginLinkClicks == 0 || waited > 8000)) {
                        // 포털 메인의 '로그인' 버튼을 눌러 통합로그인 페이지로 들어간다
                        loginLinkClicks++;
                        js("clickLoginLink()", null);
                    } else if (!openedLoginUrl && waited > (hasLoginLink ? 14000 : 6000)) {
                        // 버튼을 못 찾았거나 눌러도 안 넘어가면 통합로그인 주소를 직접 연다
                        openedLoginUrl = true;
                        web.loadUrl(LOGIN_URL);
                    }
                }
                recheckSoon();   // 아직 결과가 안 나왔으면 계속 확인 (최대 30초)
            }
        });
    }

    Runnable recheckTask;

    void recheckSoon() {
        final int token = loginToken;
        if (recheckTask != null) ui.removeCallbacks(recheckTask);   // 확인 예약은 항상 하나만
        recheckTask = new Runnable() {
            public void run() {
                if (stage == Stage.LOGGING_IN && token == loginToken && afterSettle == null) checkLogin();
            }
        };
        ui.postDelayed(recheckTask, 1500);
    }

    void loginTimeoutCheck() {
        if (stage != Stage.LOGGING_IN) return;
        if (System.currentTimeMillis() - loginStartedAt < LOGIN_TIMEOUT_MS - 100) return;
        // 직접 로그인/2단계 인증 중에는 시간 제한 없이 계속 기다린다 (사람이 입력 중)
        if (manualMode || twoStepPrompted) {
            final int token = loginToken;
            ui.postDelayed(new Runnable() { public void run() { if (token == loginToken) loginTimeoutCheck(); } }, LOGIN_TIMEOUT_MS);
            recheckSoon();
            return;
        }
        loginFailed(submitted
                ? "로그인이 됐는지 확인하지 못했어요. '사이트에서 직접 로그인하기'로 로그인해 주세요."
                : "로그인 입력칸을 찾지 못했어요. '사이트에서 직접 로그인하기'로 로그인해 주세요.");
    }

    void loginFailed(String msg) {
        if (stage != Stage.LOGGING_IN) return;
        loginToken++;
        pendingPw = null;
        showStage(Stage.LOGIN_FORM);
        loginStatus.setText("로그인 실패: " + msg);
    }

    void onLoggedIn() {
        if (recheckTask != null) ui.removeCallbacks(recheckTask);
        loginToken++;              // 남아 있는 로그인 확인/시간제한 예약을 무효화
        manualMode = false;
        twoStepPrompted = false;
        pendingPw = null;
        pwInput.setText("");
        String id = pendingId != null ? pendingId : getPreferences(MODE_PRIVATE).getString("id", "");
        userLabel.setText(id.isEmpty() ? "로그인됨" : id + " 님 로그인됨");
        CookieManager.getInstance().flush();
        // 직접 로그인/2단계 인증 때문에 사이트 화면이 떠 있었다면 앱 화면으로 되돌린다
        appLayer.setVisibility(View.VISIBLE);
        toggleBtn.setText("사이트 화면 보기");
        setWebInputEnabled(false);
        startOpeningHandbook();
    }

    // ------------------------------------------------------------------ 포털 → 수강편람

    long handbookStartedAt, handbookClickedAt;
    int handbookClicks, hoisted;
    boolean menuOpened, triedFallback;
    Runnable handbookTask;

    void startOpeningHandbook() {
        handbookStartedAt = System.currentTimeMillis();
        handbookClicks = 0;
        hoisted = 0;
        menuOpened = false;
        triedFallback = false;
        formBox.removeAllViews();
        showStage(Stage.OPENING_HANDBOOK);
        searchStatus.setText("포털로 이동해서 수강편람을 여는 중…");
        String cur = String.valueOf(web.getUrl());
        if (!cur.startsWith("https://portal.yonsei.ac.kr")) web.loadUrl(PORTAL_URL);
        else stepHandbook();
    }

    void scheduleHandbookStep(long ms) {
        if (handbookTask != null) ui.removeCallbacks(handbookTask);
        handbookTask = new Runnable() { public void run() { if (stage == Stage.OPENING_HANDBOOK) stepHandbook(); } };
        ui.postDelayed(handbookTask, ms);
    }

    /** 수강편람 화면(드롭다운 2개 이상)이 나올 때까지 메뉴 열기 → 수강편람 클릭 → iframe 직접 열기 → 예전 주소 순으로 시도 */
    void stepHandbook() {
        if (stage != Stage.OPENING_HANDBOOK) return;
        js("handbookState()", new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                if (stage != Stage.OPENING_HANDBOOK) return;
                JSONObject st;
                try { st = new JSONObject(v); } catch (Exception e) { st = new JSONObject(); }
                long now = System.currentTimeMillis();
                if (st.optInt("selects") >= 2) { finishHandbook(true); return; }
                if (now - handbookStartedAt > HANDBOOK_TIMEOUT_MS) { finishHandbook(false); return; }

                JSONArray foreign = st.optJSONArray("foreign");
                if (foreign != null && foreign.length() > 0 && hoisted < 3) {
                    // 수강편람이 다른 주소의 iframe 안에 열려 있으면 그 페이지를 직접 연다(그래야 읽을 수 있음)
                    hoisted++;
                    web.loadUrl(foreign.optString(foreign.length() - 1));
                    scheduleHandbookStep(5000);
                    return;
                }
                if (handbookClicks < 2 && (handbookClicks == 0 || now - handbookClickedAt > 10000)) {
                    js("openHandbook()", new ValueCallback<String>() {
                        public void onReceiveValue(String r) {
                            if (r.startsWith("ok")) {
                                handbookClicks++;
                                handbookClickedAt = System.currentTimeMillis();
                                scheduleHandbookStep(2500);
                            } else if (!menuOpened) {
                                menuOpened = true;            // 메뉴가 접혀 있으면 펼친 뒤 다시 찾는다
                                js("openMenu()", null);
                                scheduleHandbookStep(1500);
                            } else {
                                tryFallbackOrWait();
                            }
                        }
                    });
                    return;
                }
                tryFallbackOrWait();
            }
        });
    }

    void tryFallbackOrWait() {
        long elapsed = System.currentTimeMillis() - handbookStartedAt;
        if (!triedFallback && elapsed > 15000) {
            triedFallback = true;
            searchStatus.setText("포털 메뉴에서 수강편람을 못 찾아서 학사 편람 주소를 직접 여는 중…");
            web.loadUrl(HANDBOOK_FALLBACK_URL);
        }
        scheduleHandbookStep(2000);
    }

    void finishHandbook(boolean found) {
        if (handbookTask != null) ui.removeCallbacks(handbookTask);
        showStage(Stage.READY);
        if (found) {
            searchStatus.setText("");
            loadForm();
        } else {
            searchStatus.setText("수강편람 화면을 자동으로 열지 못했어요. 오른쪽 아래 '사이트 화면 보기'를 눌러 포털에서 "
                    + "수강편람을 직접 연 다음 '앱 화면으로'를 눌러 주세요.");
        }
    }

    /** 새 창 대신 메인 웹뷰에서 열기: 임시 웹뷰로 주소만 받아 온다. */
    void openInMainWindow(android.os.Message msg) {
        final WebView temp = new WebView(this);
        final boolean[] done = {false};
        temp.setWebViewClient(new WebViewClient() {
            void take(String url) {
                if (done[0] || url == null || url.equals("about:blank")) return;
                done[0] = true;
                web.loadUrl(url);
                ui.post(new Runnable() { public void run() { temp.destroy(); } });
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                take(r.getUrl().toString());
                return true;
            }
            @Override public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
                take(url);
                if (done[0]) v.stopLoading();
            }
        });
        WebView.WebViewTransport tr = (WebView.WebViewTransport) msg.obj;
        tr.setWebView(temp);
        msg.sendToTarget();
    }

    void logout() {
        CookieManager.getInstance().removeAllCookies(null);
        CookieManager.getInstance().flush();
        web.clearCache(false);
        courses.clear();
        resultBox.removeAllViews();
        formBox.removeAllViews();
        searchStatus.setText("");
        afterSettle = null;
        showStage(Stage.CHECKING);
        web.loadUrl(PORTAL_URL);
    }

    // ------------------------------------------------------------------ 조회 조건

    void loadForm() {
        js("readForm()", new ValueCallback<String>() {
            public void onReceiveValue(String v) { buildForm(v); }
        });
    }

    void buildForm(String json) {
        formBox.removeAllViews();
        JSONArray arr;
        try { arr = new JSONArray(json); } catch (Exception e) { arr = new JSONArray(); }
        if (arr.length() == 0) {
            searchStatus.setText("조회 조건(드롭다운)을 찾지 못했어요. '사이트 화면 보기'에서 직접 조건을 고르고 조회한 뒤 "
                    + "'지금 사이트 화면의 결과 가져오기'를 눌러 주세요.");
            return;
        }
        searchStatus.setText("");
        rebuildingForm = true;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject f = arr.optJSONObject(i);
            if (f == null) continue;
            final String id = f.optString("id");
            JSONArray opts = f.optJSONArray("options");
            if (opts == null || opts.length() == 0) continue;
            final List<String> labels = new ArrayList<>();
            final List<String> values = new ArrayList<>();
            for (int j = 0; j < opts.length(); j++) {
                JSONObject o = opts.optJSONObject(j);
                labels.add(o.optString("t"));
                values.add(o.optString("v"));
            }
            formBox.addView(text(f.optString("label"), 13, true));
            Spinner sp = new Spinner(this, Spinner.MODE_DIALOG);
            ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
            ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            sp.setAdapter(ad);
            final int sel = Math.max(0, f.optInt("selected", 0));
            sp.setSelection(sel, false);
            sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                int current = sel;
                public void onItemSelected(AdapterView<?> p, View v, int pos, long l) {
                    if (rebuildingForm || pos == current) return;
                    current = pos;
                    js("setSelect(" + q(id) + "," + q(values.get(pos)) + ")", null);
                    // 학과를 바꾸면 전공 목록이 새로 오므로 잠시 후 다시 읽는다
                    ui.postDelayed(new Runnable() { public void run() { loadForm(); } }, 1500);
                }
                public void onNothingSelected(AdapterView<?> p) { }
            });
            formBox.addView(sp, new LinearLayout.LayoutParams(-1, dp(48)));
        }
        ui.post(new Runnable() { public void run() { rebuildingForm = false; } });
    }

    // ------------------------------------------------------------------ 조회 & 결과

    void runSearch() {
        searchStatus.setText("조회하는 중…");
        busy.setVisibility(View.VISIBLE);
        js("clickSearch()", new ValueCallback<String>() {
            public void onReceiveValue(String r) {
                if (!"ok".equals(r)) {
                    busy.setVisibility(View.GONE);
                    searchStatus.setText("조회 버튼을 찾지 못했어요. '사이트 화면 보기'에서 직접 조회해 주세요.");
                    return;
                }
                ui.postDelayed(new Runnable() { public void run() { scrapeResults(0); } }, 2500);
            }
        });
    }

    void scrapeResults(final int attempt) {
        busy.setVisibility(View.VISIBLE);
        js("scrape()", new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                JSONObject o;
                try { o = new JSONObject(v); } catch (Exception e) { o = new JSONObject(); }
                JSONArray rows = o.optJSONArray("rows");
                if ((rows == null || rows.length() == 0) && attempt < 3) {
                    ui.postDelayed(new Runnable() { public void run() { scrapeResults(attempt + 1); } }, 1500);
                    return;
                }
                busy.setVisibility(View.GONE);
                headers = o.optJSONArray("headers") != null ? o.optJSONArray("headers") : new JSONArray();
                courses.clear();
                if (rows != null) for (int i = 0; i < rows.length(); i++) {
                    JSONObject r = rows.optJSONObject(i);
                    Course c = new Course();
                    JSONArray cells = r.optJSONArray("cells");
                    for (int j = 0; cells != null && j < cells.length(); j++) c.cells.add(cells.optString(j));
                    c.hasSyllabus = r.optBoolean("syl");
                    courses.add(c);
                }
                searchStatus.setText(courses.isEmpty() ? "결과가 없어요." : courses.size() + "개 과목 · 과목을 누르면 강의계획서를 볼 수 있어요.");
                renderResults();
                setSiteVisible(false);
            }
        });
    }

    String header(int i) {
        String h = headers.optString(i, "");
        return h.isEmpty() ? "항목" + (i + 1) : h;
    }

    /** 헤더 이름으로 과목명 칸을 찾고, 없으면 두 번째 칸. */
    String courseTitle(Course c) {
        for (int i = 0; i < headers.length() && i < c.cells.size(); i++)
            if (header(i).contains("과목명") || header(i).contains("교과목")) return c.cells.get(i);
        return c.cells.size() > 1 ? c.cells.get(1) : (c.cells.isEmpty() ? "?" : c.cells.get(0));
    }

    void renderResults() {
        resultBox.removeAllViews();
        for (int i = 0; i < courses.size(); i++) {
            final int idx = i;
            Course c = courses.get(i);
            LinearLayout card = vbox();
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFFF4F7FA);
            bg.setCornerRadius(dp(10));
            card.setBackground(bg);
            TextView t = text(courseTitle(c), 16, true);
            card.addView(t);
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < c.cells.size(); j++) {
                if (c.cells.get(j).isEmpty()) continue;
                sb.append(header(j)).append(": ").append(c.cells.get(j)).append('\n');
            }
            TextView d = text(sb.toString().trim(), 13, false);
            d.setTextColor(0xFF444C55);
            card.addView(d);
            TextView tag = text(!c.syllabus.isEmpty() ? "✔ 강의계획서 받음" : (c.hasSyllabus ? "강의계획서 보기 ›" : ""), 13, true);
            tag.setTextColor(BLUE);
            card.addView(tag);
            card.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { openSyllabus(idx); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(10);
            resultBox.addView(card, lp);
        }
    }

    // ------------------------------------------------------------------ 강의계획서

    interface TextCb { void done(String text); }

    TextCb popupCb;          // 새 창(팝업)으로 열린 강의계획서를 받을 곳
    Dialog popupDialog;

    void openSyllabus(final int idx) {
        final Course c = courses.get(idx);
        if (!c.syllabus.isEmpty()) { showText(courseTitle(c), c.syllabus); return; }
        searchStatus.setText("강의계획서 여는 중…");
        fetchSyllabus(idx, false, new TextCb() {
            public void done(String text) {
                searchStatus.setText(courses.size() + "개 과목");
                if (text.isEmpty()) toast("강의계획서를 가져오지 못했어요. '사이트 화면 보기'에서 확인해 주세요.");
                else showText(courseTitle(c), text);
                renderResults();
            }
        });
    }

    /** 행의 강의계획서 버튼을 누르고, 새 창 / 화면 이동 / 레이어 팝업 중 어떤 식으로 열리든 글자를 받는다. */
    void fetchSyllabus(final int idx, final boolean silent, final TextCb cb) {
        final Course c = courses.get(idx);
        final String urlBefore = web.getUrl();
        final boolean[] finished = {false};
        final TextCb once = new TextCb() {
            public void done(String t) {
                if (finished[0]) return;
                finished[0] = true;
                popupCb = null;
                afterSettle = null;
                c.syllabus = t == null ? "" : t.trim();
                cb.done(c.syllabus);
            }
        };
        popupCb = once;
        popupSilent = silent;
        js("clickSyllabus(" + idx + ")", new ValueCallback<String>() {
            public void onReceiveValue(String r) {
                if (!"ok".equals(r)) { once.done(""); return; }
                // 같은 창에서 다른 페이지로 넘어간 경우
                afterSettle = new Runnable() {
                    public void run() {
                        if (finished[0]) return;
                        js("bodyText()", new ValueCallback<String>() {
                            public void onReceiveValue(String t) {
                                once.done(t);
                                if (web.canGoBack() && !String.valueOf(web.getUrl()).equals(urlBefore)) web.goBack();
                            }
                        });
                    }
                };
                // 같은 화면에 레이어로 뜬 경우
                ui.postDelayed(new Runnable() {
                    public void run() {
                        if (finished[0]) return;
                        js("popupText()", new ValueCallback<String>() {
                            public void onReceiveValue(String t) { if (!t.isEmpty()) once.done(t); }
                        });
                    }
                }, 2000);
                ui.postDelayed(new Runnable() { public void run() { once.done(""); } }, 15000);
            }
        });
    }

    boolean popupSilent;

    void openPopupWindow(android.os.Message msg) {
        final WebView pop = new WebView(this);
        setupPopup(pop);
        WebView.WebViewTransport tr = (WebView.WebViewTransport) msg.obj;
        tr.setWebView(pop);
        msg.sendToTarget();

        popupDialog = new Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        LinearLayout box = vbox();
        Button close = flatButton("닫기");
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { popupDialog.dismiss(); }
        });
        box.addView(close);
        box.addView(pop, new LinearLayout.LayoutParams(-1, 0, 1));
        popupDialog.setContentView(box);
        popupDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface d) { pop.destroy(); }
        });
        // 모두 받기 중에는 창을 띄우지 않고 글자만 읽는다
        if (!popupSilent) popupDialog.show();
    }

    void setupPopup(final WebView pop) {
        WebSettings s = pop.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        CookieManager.getInstance().setAcceptThirdPartyCookies(pop, true);
        pop.setWebChromeClient(new WebChromeClient() {
            @Override public void onCloseWindow(WebView w) { if (popupDialog != null) popupDialog.dismiss(); }
        });
        pop.setWebViewClient(new WebViewClient() {
            Runnable read;
            @Override public void onPageFinished(final WebView v, String url) {
                if (read != null) ui.removeCallbacks(read);
                read = new Runnable() {
                    public void run() {
                        v.evaluateJavascript("document.body?document.body.innerText:''", new ValueCallback<String>() {
                            public void onReceiveValue(String raw) {
                                String t = "";
                                try { Object o = new JSONTokener(raw).nextValue(); if (o instanceof String) t = (String) o; }
                                catch (Exception ignored) { }
                                TextCb cb = popupCb;
                                if (cb != null && !t.trim().isEmpty()) {
                                    cb.done(t);
                                    if (popupSilent && popupDialog != null) popupDialog.dismiss();
                                }
                            }
                        });
                    }
                };
                ui.postDelayed(read, SETTLE_MS);
            }
        });
    }

    void fetchAllSyllabi(final int from) {
        int i = from;
        while (i < courses.size() && (!courses.get(i).hasSyllabus || !courses.get(i).syllabus.isEmpty())) i++;
        if (i >= courses.size()) {
            busy.setVisibility(View.GONE);
            searchStatus.setText("강의계획서 받기 완료 · 'CSV 저장'으로 내보낼 수 있어요.");
            renderResults();
            return;
        }
        final int idx = i;
        busy.setVisibility(View.VISIBLE);
        searchStatus.setText("강의계획서 받는 중… " + (idx + 1) + "/" + courses.size());
        fetchSyllabus(idx, true, new TextCb() {
            public void done(String text) {
                if (text.isEmpty()) courses.get(idx).hasSyllabus = false;   // 다시 시도하지 않음
                ui.postDelayed(new Runnable() { public void run() { fetchAllSyllabi(idx + 1); } }, 800);
            }
        });
    }

    void showText(String title, final String body) {
        TextView tv = text(body, 14, false);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(20), dp(12), dp(20), dp(12));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("닫기", null)
                .setNeutralButton("공유", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body);
                        startActivity(Intent.createChooser(i, "강의계획서 공유"));
                    }
                })
                .show();
    }

    // ------------------------------------------------------------------ CSV

    void saveCsv() {
        if (courses.isEmpty()) { toast("먼저 조회해 주세요."); return; }
        StringBuilder sb = new StringBuilder("﻿");
        int cols = headers.length();
        for (Course c : courses) cols = Math.max(cols, c.cells.size());
        for (int i = 0; i < cols; i++) sb.append(csv(header(i))).append(',');
        sb.append(csv("강의계획서")).append('\n');
        for (Course c : courses) {
            for (int i = 0; i < cols; i++) sb.append(csv(i < c.cells.size() ? c.cells.get(i) : "")).append(',');
            sb.append(csv(c.syllabus)).append('\n');
        }
        String name = "yonsei_courses_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.KOREA).format(new Date()) + ".csv";
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, "text/csv");
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            OutputStream os = getContentResolver().openOutputStream(uri);
            os.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            os.close();
            toast("다운로드 폴더에 저장했어요: " + name);
        } catch (Exception e) {
            toast("저장 실패: " + e.getMessage());
        }
    }

    static String csv(String s) {
        return "\"" + (s == null ? "" : s.replace("\"", "\"\"")) + "\"";
    }

    // ------------------------------------------------------------------ 기타

    @Override
    public void onBackPressed() {
        if (appLayer.getVisibility() != View.VISIBLE) {
            if (web.canGoBack()) web.goBack(); else setSiteVisible(false);
            return;
        }
        super.onBackPressed();
    }

    String readAsset(String name) {
        try {
            InputStream in = getAssets().open(name);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return out.toString("UTF-8");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(pwInput.getWindowToken(), 0);
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    LinearLayout vbox() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }

    LinearLayout hbox() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    View spacer(int h) { View v = new View(this); v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h))); return v; }

    View spacerW(int w) { View v = new View(this); v.setLayoutParams(new LinearLayout.LayoutParams(dp(w), 1)); return v; }

    TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(0xFF1D2733);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    TextView section(String s) {
        TextView t = text(s, 15, true);
        t.setPadding(0, dp(16), 0, dp(4));
        return t;
    }

    EditText input(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        e.setSingleLine(true);
        e.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(56)));
        return e;
    }

    Button button(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BLUE);
        bg.setCornerRadius(dp(10));
        b.setBackground(bg);
        b.setPadding(dp(18), 0, dp(18), 0);
        return b;
    }

    Button flatButton(String s) {
        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
        b.setText(s);
        b.setTextColor(BLUE);
        b.setAllCaps(false);
        return b;
    }
}
