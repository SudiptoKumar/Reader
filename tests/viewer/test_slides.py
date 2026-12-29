"""Slide counter, Present and Export helpers, on every deck the viewer draws.

A .pptx deck's slides, a legacy PowerPoint outline's slide sections and an
OpenDocument presentation's slide sections are counted the same way by
present.js: the counter in normal view follows the scroll, Present and
Export stand it aside, and vwExportShow leaves one slide on show to crop.
"""

from helpers import wait_until_done


def counter(page):
    return page.evaluate(
        "() => { const c = document.querySelector('#vw-slide-counter');"
        " return c ? { text: c.textContent, shown: c.style.display !== 'none' } : null; }"
    )


def test_pptx_counter_follows_the_scroll(viewer, page):
    viewer("pptx.html", "deck.pptx")
    page.wait_for_function("() => window.vwSlideCount && vwSlideCount() >= 3", timeout=40000)
    wait_until_done(page)
    page.wait_for_function(
        "() => { const c = document.querySelector('#vw-slide-counter');"
        " return c && c.style.display !== 'none'; }", timeout=10000)
    assert counter(page)["text"].endswith("/ 3")
    page.evaluate("() => vwGoSlide(2)")
    page.wait_for_function(
        "() => document.querySelector('#vw-slide-counter').textContent === '3 / 3'",
        timeout=10000)
    page.evaluate("() => window.scrollTo(0, 0)")
    page.wait_for_function(
        "() => document.querySelector('#vw-slide-counter').textContent === '1 / 3'",
        timeout=10000)


def test_present_and_export_stand_the_counter_aside(viewer, page):
    viewer("pptx.html", "deck.pptx")
    page.wait_for_function("() => window.vwSlideCount && vwSlideCount() >= 3", timeout=40000)
    wait_until_done(page)
    page.evaluate("() => vwPresent(1)")
    assert counter(page)["shown"] is False
    page.evaluate("() => vwPresentExit()")
    page.wait_for_function(
        "() => document.querySelector('#vw-slide-counter').style.display !== 'none'",
        timeout=10000)
    page.evaluate("() => vwExportShow(1)")
    assert counter(page)["shown"] is False
    shown = page.evaluate(
        "() => [...document.querySelectorAll('#result .slide')]"
        ".map((s) => s.style.display !== 'none')")
    assert shown == [False, True, False]
    assert page.evaluate("() => vwSlideRect(1)").count(",") == 5
    # PPTXjs writes its spaces as no-break spaces
    assert "What" in page.evaluate("() => vwSlideText(1)")
    page.evaluate("() => vwExportDone()")
    shown = page.evaluate(
        "() => [...document.querySelectorAll('#result .slide')]"
        ".every((s) => s.style.display !== 'none')")
    assert shown


def test_legacy_ppt_outline_has_slide_sections_and_a_counter(viewer, page):
    viewer("prose.html", "outline.ppt")
    page.wait_for_function(
        "() => document.querySelectorAll('.vw-slide').length === 3", timeout=20000)
    assert page.evaluate("() => vwSlideCount()") == 3
    page.wait_for_function(
        "() => { const c = document.querySelector('#vw-slide-counter');"
        " return c && c.textContent.endsWith('/ 3'); }", timeout=10000)
    page.evaluate("() => vwExportShow(2)")
    shown = page.evaluate(
        "() => [...document.querySelectorAll('.vw-slide')]"
        ".map((s) => s.style.display !== 'none')")
    assert shown == [False, False, True]
    page.evaluate("() => vwExportDone()")


def test_odp_outline_has_each_slide_with_its_notes(viewer, page):
    viewer("prose.html", "deck.odp")
    page.wait_for_function(
        "() => document.querySelectorAll('.vw-slide').length === 3", timeout=20000)
    text = page.evaluate("() => document.querySelector('.vw-paper').innerText")
    order = ["Slide 1", "Riverside Footbridge Survey", "Deck boards and railings",
             "Drainage outlets", "Notes", "Bring the moisture meter.",
             "Slide 2 - Timeline", "Week one: north span", "Week two: south span",
             "Slide 3", "No text or pictures on this slide"]
    places = [text.index(part) for part in order]
    assert places == sorted(places)
    assert "An outline of this presentation" in text
    assert page.evaluate("() => vwSlideCount()") == 3
    page.wait_for_function(
        "() => { const c = document.querySelector('#vw-slide-counter');"
        " return c && c.textContent.endsWith('/ 3'); }", timeout=10000)
    page.evaluate("() => vwPresent(0)")
    assert counter(page)["shown"] is False
    page.evaluate("() => vwPresentExit()")
