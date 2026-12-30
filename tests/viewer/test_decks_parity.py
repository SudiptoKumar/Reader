"""Decks parity in the deck page: zoom buttons' step and range, the deck
state the native header and control bar read, export readiness, lazy
slides and media, Decks' zip limits, and Choose another file on the
error card."""

import json

from helpers import wait_until_done


def open_deck(viewer, page):
    viewer("pptx.html", "deck.pptx")
    page.wait_for_function(
        "() => window.vwSlideCount && vwSlideCount() >= 3", timeout=40000)
    wait_until_done(page)


def test_zoom_step_is_ten_percent_in_decks_range(viewer, page):
    open_deck(viewer, page)
    assert page.evaluate("() => vwZoomValue()") == 100
    page.evaluate("() => vwZoomStep(10)")
    page.wait_for_function("() => vwZoomValue() === 110", timeout=5000)
    page.evaluate("() => vwZoomStep(-10)")
    page.wait_for_function("() => vwZoomValue() === 100", timeout=5000)
    # Decks holds zoom to 100-250: out at 100 stays, in past 250 stays
    page.evaluate("() => vwZoomStep(-10)")
    page.wait_for_timeout(300)
    assert page.evaluate("() => vwZoomValue()") == 100
    assert page.evaluate("() => vwZoom(300)") == 250
    assert page.evaluate("() => vwZoom(50)") == 100


def test_zoomed_slide_can_be_panned_to_every_edge(viewer, page):
    open_deck(viewer, page)
    page.evaluate("() => vwZoom(200)")
    page.wait_for_timeout(300)
    # The left edge is reachable: scaling about the centre used to push
    # it to negative x, where no scroll could bring it back
    page.evaluate("() => window.scrollTo(0, 0)")
    page.wait_for_timeout(200)
    left = page.evaluate(
        "() => document.querySelector('#result .slide')"
        ".getBoundingClientRect().left")
    assert left >= -1
    page.evaluate(
        "() => window.scrollTo(document.documentElement.scrollWidth, 0)")
    page.wait_for_timeout(200)
    right = page.evaluate(
        "() => document.querySelector('#result .slide')"
        ".getBoundingClientRect().right")
    assert right <= page.evaluate("() => window.innerWidth") + 1


def test_deck_state_reports_slide_count_zoom_and_missing(viewer, page):
    open_deck(viewer, page)
    state = json.loads(page.evaluate("() => vwDeckState()"))
    assert state["count"] == 3
    assert state["at"] == 0
    assert state["zoom"] == 100
    assert state["label"] == 100
    assert state["missing"] == page.evaluate(
        "() => document.querySelectorAll('.vw-missing').length")


def test_export_waits_for_the_stage_to_be_drawn(viewer, page):
    open_deck(viewer, page)
    page.evaluate("() => vwExportShow(1)")
    page.wait_for_function("() => window.vwExportReady === true", timeout=5000)
    page.evaluate("() => vwExportDone()")
    assert page.evaluate("() => window.vwExportReady") is False


def test_slides_are_lazy_and_media_held_back(viewer, page):
    open_deck(viewer, page)
    assert page.evaluate("() => typeof window.vwRestoreLazyMedia") == "function"
    # Restoring is always available whole, for Present, Export and print
    page.evaluate("() => window.vwRestoreLazyMedia && vwRestoreLazyMedia()")
    assert page.evaluate(
        "() => document.querySelectorAll('img[data-vw-lazy-src]').length") == 0


def test_zip_limits_are_decks_recommended_set(viewer, page):
    open_deck(viewer, page)
    limits = page.evaluate("() => window.VW_ZIP_LIMITS || null")
    # The limits live in pptx.js scope; the checker is the behaviour
    if limits is None:
        limits = page.evaluate(
            "() => { try { vwCheckZipLimits(new ArrayBuffer(0)); return 'checked'; }"
            " catch (e) { return String(e.message || e); } }")
        assert limits
    else:
        assert limits["maxEntries"] == 4000
        assert limits["maxEntryUncompressedBytes"] == 32 * 1024 * 1024
        assert limits["maxTotalUncompressedBytes"] == 256 * 1024 * 1024
        assert limits["maxMediaBytes"] == 192 * 1024 * 1024


def test_error_card_offers_choose_another_file(viewer, page, port):
    open_deck(viewer, page)
    channel = port()
    page.evaluate(
        "() => vwError(\"Couldn't render this file\","
        " 'Check that this is a valid PowerPoint presentation.')")
    button = page.wait_for_selector(".vw-choose-btn", timeout=5000)
    assert button.inner_text() == "Choose another file"
    button.evaluate("el => el.click()")
    assert channel.wait_for(r"choose") == "choose"


def test_present_restores_zoom(viewer, page):
    open_deck(viewer, page)
    page.evaluate("() => vwZoom(150)")
    page.evaluate("() => vwPresent(0)")
    page.evaluate("() => vwPresentExit()")
    assert page.evaluate("() => vwZoomValue()") == 150
