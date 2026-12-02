# -*- coding: utf-8 -*-
"""BusTrackr 界面走查：四项功能截图验证"""
import sys
from playwright.sync_api import sync_playwright

BASE = "http://127.0.0.1:8620"
OUT = "qa"

def main():
    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={"width": 1440, "height": 900})
        page.goto(BASE, wait_until="networkidle")
        page.wait_for_timeout(5000)

        # 1) 首页（横向轨道 + 车队雷达）
        page.screenshot(path=f"{OUT}/qa1-home.png")
        print("qa1 home ok")

        # 2) 纵向时间轴
        page.click('#viewModeSeg button[data-mode="vertical"]')
        page.wait_for_timeout(800)
        page.screenshot(path=f"{OUT}/qa2-vertical.png")
        print("qa2 vertical ok")
        page.click('#viewModeSeg button[data-mode="horizontal"]')
        page.wait_for_timeout(400)

        # 3) 拼音首字母 rmgc
        page.fill("#searchInput", "rmgc")
        page.wait_for_timeout(1200)
        page.screenshot(path=f"{OUT}/qa3-pinyin.png")
        sug = page.inner_text("#searchResults")
        print("qa3 pinyin ok, has 人民广场:", "人民广场" in sug)

        # 4) 切换到上海，汉字搜索人民广场
        page.select_option("#citySelect", label="上海")
        page.wait_for_timeout(800)
        page.fill("#searchInput", "人民广场")
        page.wait_for_timeout(1800)
        page.screenshot(path=f"{OUT}/qa4-search.png")
        print("qa4 search ok")

        # 5) 打开多站台枢纽
        items = page.query_selector_all("#searchResults .result-item")
        clicked = False
        for it in items:
            txt = it.inner_text()
            if ("站台" in txt or "枢纽" in txt or "查看" in txt) and "→" not in txt:
                it.click()
                clicked = True
                break
        page.wait_for_timeout(2000)
        vis = page.is_visible("#hubModal .modal-box")
        print("qa5 hub ok, modal visible:", vis)
        page.screenshot(path=f"{OUT}/qa5-hub.png")

        # 切换站台 tab
        if vis:
            tabs = page.query_selector_all("#hubTabs .hub-tab")
            print("hub tabs:", len(tabs))
            if len(tabs) > 1:
                tabs[1].click()
                page.wait_for_timeout(600)
                page.screenshot(path=f"{OUT}/qa6-hub-tab2.png")
                print("qa6 hub tab2 ok")
            page.click("#hubClose")
            page.wait_for_timeout(300)

        # 6) 上海 71路（带地铁换乘标签）
        page.fill("#searchInput", "71")
        page.wait_for_timeout(1800)
        items = page.query_selector_all("#searchResults .result-item")
        for it in items:
            t = it.inner_text()
            if t.startswith("71") and "→" in t:
                it.click()
                break
        page.wait_for_timeout(3000)
        page.screenshot(path=f"{OUT}/qa7-line71.png")
        print("qa7 line71 ok")

        # 纵向视角
        page.click('#viewModeSeg button[data-mode="vertical"]')
        page.wait_for_timeout(800)
        page.screenshot(path=f"{OUT}/qa8-vertical71.png")
        print("qa8 vertical71 ok")

        browser.close()
        print("ALL QA DONE")

if __name__ == "__main__":
    sys.exit(main())
