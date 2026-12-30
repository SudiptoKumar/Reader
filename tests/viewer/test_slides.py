"""Slide counter, Present and Export helpers, on every deck the viewer draws.

A .pptx deck's slides, a legacy PowerPoint outline's slide sections and an
OpenDocument presentation's slide sections are counted the same way by
present.js: the counter in normal view follows the scroll, Present and
Export stand it aside, and vwExportShow leaves one slide on show to crop.
"""

import json

from helpers import wait_for_page, wait_until_done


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
    # Decks steps smoothly; let the travel finish before jumping back
    page.wait_for_function("() => window.scrollY > 500", timeout=10000)
    page.wait_for_timeout(1000)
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
    # The whole slide stands fitted on the export stage, inside the screen
    rect = [float(v) for v in page.evaluate("() => vwSlideRect(1)").split(",")]
    assert len(rect) == 6
    assert rect[0] >= 0 and rect[1] >= 0
    assert rect[0] + rect[2] <= rect[4] + 1
    assert rect[1] + rect[3] <= rect[5] + 1
    assert page.evaluate(
        "() => !!document.querySelector('#vw-export-stage .vw-present-slide')")
    # PPTXjs writes its spaces as no-break spaces, and its text in <SAPN>.
    # The selectable text is one run per word with its exact box, effective
    # size and baseline, as Decks extracts it, in reading order
    words = json.loads(page.evaluate("() => vwSlideText(1)"))
    assert len(words) > 5
    assert "What" in [word["t"] for word in words]
    for word in words:
        assert word["t"] and not any(c.isspace() for c in word["t"])
        assert 0 <= word["x"] <= 1 and 0 < word["w"] <= 1
        assert 0 <= word["y"] <= 1 and 0 < word["h"] <= 1
        assert word["s"] > 0 and word["b"] > 0
    assert any(word.get("sp") == 1 for word in words)
    tops = [word["y"] for word in words]
    assert tops == sorted(tops) or all(
        b >= a - 0.02 for a, b in zip(tops, tops[1:]))
    page.evaluate("() => vwExportDone()")
    assert page.evaluate("() => !document.querySelector('#vw-export-stage')")


def test_legacy_ppt_outline_has_slide_sections_and_a_counter(viewer, page):
    viewer("prose.html", "outline.ppt")
    page.wait_for_function(
        "() => document.querySelectorAll('.vw-slide').length === 3", timeout=20000)
    assert page.evaluate("() => vwSlideCount()") == 3
    page.wait_for_function(
        "() => { const c = document.querySelector('#vw-slide-counter');"
        " return c && c.textContent.endsWith('/ 3'); }", timeout=10000)
    page.evaluate("() => vwExportShow(2)")
    rect = [float(v) for v in page.evaluate("() => vwSlideRect(2)").split(",")]
    assert rect[0] >= 0 and rect[1] >= 0
    assert rect[0] + rect[2] <= rect[4] + 1
    assert rect[1] + rect[3] <= rect[5] + 1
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
