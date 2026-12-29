"""Present mode, as Decks presents a deck and PDF Viewer presents a PDF.

A black stage fills the screen, the slide or page is fitted whole and
centred on it, and no counter or Exit stands over it until Back is
pressed. Back again puts them away. A deck steps on a tap on either half
or a swipe; a PDF steps on a swipe only and leaves on a double tap.
"""

import json

from helpers import wait_for_page, wait_until_done


def state(page):
    return json.loads(page.evaluate("() => vwPresentState()"))


def stage(page):
    return page.evaluate(
        "() => { const s = document.querySelector('#vw-present');"
        " const w = document.querySelector('#vw-present .vw-present-slide');"
        " const o = document.querySelector('#vw-present-overlay');"
        " if (!s || !w) return null;"
        " const r = w.getBoundingClientRect();"
        " return { bg: getComputedStyle(s).backgroundColor,"
        "   left: r.left, top: r.top, right: r.right, bottom: r.bottom,"
        "   width: innerWidth, height: innerHeight, overlay: o.style.opacity,"
        "   counter: document.querySelector('#vw-present-counter').textContent }; }"
    )


def assert_fitted_whole(box):
    assert box["bg"] == "rgb(0, 0, 0)"
    assert box["left"] >= -1 and box["top"] >= -1
    assert box["right"] <= box["width"] + 1
    assert box["bottom"] <= box["height"] + 1
    # Fitted, not shrunk into a corner: one pair of edges meets the screen
    assert box["right"] - box["left"] > box["width"] - 2 or \
        box["bottom"] - box["top"] > box["height"] - 2


def test_deck_present_is_full_screen_until_back(viewer, page):
    viewer("pptx.html", "deck.pptx")
    page.wait_for_function(
        "() => window.vwSlideCount && vwSlideCount() >= 3", timeout=40000)
    wait_until_done(page)
    page.evaluate("() => vwGoSlide(1)")
    page.evaluate("() => vwPresent(-1)")
    box = stage(page)
    assert_fitted_whole(box)
    # Starts on the current slide, with the counter hidden
    assert state(page)["at"] == 1
    assert box["counter"] == "2 / 3"
    assert box["overlay"] == "0"
    # A tap on the right half steps on, the left half steps back
    page.mouse.click(box["width"] * 0.75, box["height"] / 2)
    assert state(page)["at"] == 2
    page.mouse.click(box["width"] * 0.25, box["height"] / 2)
    assert state(page)["at"] == 1
    # Back stands Exit, the count and prev/next up; Back again hides them
    page.evaluate("() => vwPresentBack()")
    assert stage(page)["overlay"] == "1"
    assert page.evaluate(
        "() => !!document.querySelector('#vw-present-exit')"
        " && !!document.querySelector('#vw-present-prev')"
        " && !!document.querySelector('#vw-present-next')")
    page.evaluate("() => vwPresentBack()")
    assert stage(page)["overlay"] == "0"
    assert state(page)["active"] is True
    # Prev/next step without putting the overlay away
    page.evaluate("() => vwPresentBack()")
    page.click("#vw-present-next")
    assert state(page)["at"] == 2
    assert stage(page)["overlay"] == "1"
    assert page.evaluate(
        "() => document.querySelector('#vw-present-next').disabled")
    # Exit leaves and takes the stage away
    page.click("#vw-present-exit")
    assert state(page)["active"] is False
    assert page.evaluate("() => !document.querySelector('#vw-present')")


def test_outline_present_fits_the_slide_whole(viewer, page):
    viewer("prose.html", "deck.odp")
    page.wait_for_function(
        "() => document.querySelectorAll('.vw-slide').length === 3", timeout=20000)
    page.evaluate("() => vwPresent(0)")
    assert_fitted_whole(stage(page))
    assert stage(page)["counter"] == "1 / 3"
    page.evaluate("() => vwPresentExit()")
    assert state(page)["active"] is False


def test_pdf_present_is_black_fit_and_double_tap_leaves(viewer, page):
    viewer("pdf.html", "six-pages.pdf")
    wait_for_page(page, 0)
    page.evaluate("() => vwPresent(0)")
    box = stage(page)
    assert_fitted_whole(box)
    assert box["overlay"] == "0"
    assert box["counter"] == "1 / 6"
    # The cloned page carries its picture, not a blank canvas
    assert page.evaluate(
        "() => document.querySelector('#vw-present canvas').width > 300")
    here = state(page)
    assert here["pdf"] is True and here["h"] > here["w"] > 0
    # Back: Exit and the count only, no prev/next on a PDF
    page.evaluate("() => vwPresentBack()")
    assert stage(page)["overlay"] == "1"
    assert page.evaluate(
        "() => { const b = document.querySelector('#vw-present-prev');"
        " return !b || b.offsetParent === null; }")
    page.evaluate("() => vwPresentBack()")
    assert stage(page)["overlay"] == "0"
    # A tap does not turn a PDF page
    page.mouse.click(box["width"] * 0.75, box["height"] / 2)
    assert state(page)["at"] == 0
    # A swipe turns it, and the page stepped to is drawn on the stage
    page.evaluate(
        "() => { const x = innerWidth * 0.8, y = innerHeight / 2;"
        " const touch = (type, cx) => document.dispatchEvent(new TouchEvent(type,"
        "   { bubbles: true,"
        "     touches: type === 'touchstart' ? [new Touch({ identifier: 1,"
        "       target: document.body, clientX: cx, clientY: y })] : [],"
        "     changedTouches: [new Touch({ identifier: 1,"
        "       target: document.body, clientX: cx, clientY: y })] }));"
        " touch('touchstart', x); touch('touchend', x - 300); }")
    page.wait_for_function(
        "() => JSON.parse(vwPresentState()).at === 1", timeout=5000)
    page.wait_for_function(
        "() => !JSON.parse(vwPresentState()).animating", timeout=5000)
    page.wait_for_function(
        "() => document.querySelector('#vw-present canvas').width > 300",
        timeout=20000)
    # Double tap leaves
    page.evaluate(
        "() => { const x = innerWidth / 2, y = innerHeight / 2;"
        " for (let i = 0; i < 2; i++) {"
        "   document.dispatchEvent(new TouchEvent('touchstart',"
        "     { bubbles: true, touches: [new Touch({ identifier: i,"
        "       target: document.body, clientX: x, clientY: y })] }));"
        "   document.dispatchEvent(new TouchEvent('touchend',"
        "     { bubbles: true, changedTouches: [new Touch({ identifier: i,"
        "       target: document.body, clientX: x, clientY: y })] })); } }")
    assert state(page)["active"] is False
    assert page.evaluate("() => !document.querySelector('#vw-present')")


def touch(page, *steps):
    """One finger through (kind, dx) steps from the middle of the stage."""
    page.evaluate(
        """(steps) => {
          const x = innerWidth / 2, y = innerHeight / 2;
          for (const [type, dx] of steps) {
            document.dispatchEvent(new TouchEvent(type, {
              bubbles: true, cancelable: true,
              touches: type === 'touchend' ? [] : [new Touch({
                identifier: 1, target: document.body, clientX: x + dx, clientY: y })],
              changedTouches: [new Touch({
                identifier: 1, target: document.body, clientX: x + dx, clientY: y })],
            }));
          }
        }""",
        arg=[list(step) for step in steps],
    )


def wrap_style(page):
    return page.evaluate(
        "() => { const w = document.querySelector('#vw-present .vw-present-slide');"
        " return w ? { transform: w.style.transform, opacity: w.style.opacity } : null; }"
    )


def test_pdf_present_page_follows_the_finger(viewer, page):
    viewer("pdf.html", "six-pages.pdf")
    wait_for_page(page, 0)
    page.evaluate("() => vwPresent(0)")
    # The page follows at 0.85 of the finger and fades, still page 1
    touch(page, ("touchstart", 0), ("touchmove", -200))
    style = wrap_style(page)
    assert style["transform"] == "translateX(-170px)"
    assert 0.35 < float(style["opacity"]) < 1
    assert state(page)["dragging"] is True
    assert state(page)["at"] == 0
    # Letting go past the swipe distance throws it and page 2 arrives settled
    touch(page, ("touchend", -200))
    page.wait_for_function(
        "() => JSON.parse(vwPresentState()).at === 1", timeout=5000)
    page.wait_for_function(
        "() => !JSON.parse(vwPresentState()).animating", timeout=5000)
    assert wrap_style(page) == {"transform": "", "opacity": ""}
    # A small pull snaps back to the same page
    touch(page, ("touchstart", 0), ("touchmove", -40), ("touchend", -40))
    assert state(page)["at"] == 1
    page.wait_for_function(
        "() => document.querySelector('#vw-present .vw-present-slide')"
        ".style.transform === ''",
        timeout=5000)
    assert state(page)["at"] == 1
    # A swipe past the first page snaps back too, it does not wrap or stick
    page.evaluate("() => vwPresentExit()")
    page.evaluate("() => vwPresent(0)")
    touch(page, ("touchstart", 0), ("touchmove", 300), ("touchend", 300))
    page.wait_for_function(
        "() => document.querySelector('#vw-present .vw-present-slide')"
        ".style.transform === ''",
        timeout=5000)
    assert state(page)["at"] == 0
    assert state(page)["animating"] is False
