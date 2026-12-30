"use strict";

/*
 * MOBI and AZW books, read by Reader's own parser: the Palm database records,
 * the PalmDOC compression the text records use, the MOBI and EXTH headers
 * for the title and author, and the image records the text points at.
 *
 * What it does not do, and says so on the card instead: a book under DRM, and
 * a book packed with HUFF/CDIC rather than PalmDOC. An AZW3's KF8 parts are
 * shown in record order; the skeleton-and-insertion reconstruction a Kindle
 * does is not attempted, so a KF8 book's layout can differ from a Kindle's.
 */

function vwMobiU16(bytes, at) {
  return ((bytes[at] << 8) | bytes[at + 1]) >>> 0;
}

function vwMobiU32(bytes, at) {
  return ((bytes[at] << 24) | (bytes[at + 1] << 16) |
    (bytes[at + 2] << 8) | bytes[at + 3]) >>> 0;
}

/* PalmDOC decompression: literal runs, a space folded into the next letter,
   and length/distance pairs reaching back into what is already out. */
function vwPalmDocDecompress(bytes) {
  var out = [];
  var i = 0;
  while (i < bytes.length) {
    var c = bytes[i++];
    if (c >= 1 && c <= 8) {
      for (var j = 0; j < c && i < bytes.length; j++) out.push(bytes[i++]);
    } else if (c < 0x80) {
      out.push(c);
    } else if (c >= 0xC0) {
      out.push(0x20);
      out.push(c ^ 0x80);
    } else {
      if (i >= bytes.length) break;
      var next = bytes[i++];
      var distance = (((c & 0x3F) << 8) | next) >> 3;
      var length = (next & 7) + 3;
      if (distance === 0 || distance > out.length) {
        throw new Error("This book's text is damaged.");
      }
      for (var k = 0; k < length; k++) out.push(out[out.length - distance]);
    }
  }
  return new Uint8Array(out);
}

/* How many bytes at the end of a text record are not text: the trailing
   entries the MOBI header's extra-data flags describe. */
function vwMobiTrailingSize(bytes, flags) {
  function variableLength(end) {
    var result = 0;
    var shift = 0;
    var at = end;
    while (at > 0) {
      var value = bytes[--at];
      result |= (value & 0x7F) << shift;
      shift += 7;
      if ((value & 0x80) !== 0 || shift >= 28) break;
    }
    return result;
  }
  var size = 0;
  var test = flags >> 1;
  while (test !== 0) {
    if ((test & 1) !== 0) size += variableLength(bytes.length - size);
    test >>= 1;
  }
  if ((flags & 1) !== 0 && bytes.length - size > 0) {
    size += (bytes[bytes.length - size - 1] & 3) + 1;
  }
  return Math.min(size, bytes.length);
}

function vwMobiDecodeText(bytes, encoding) {
  var label = encoding === 65001 ? "utf-8" : "windows-1252";
  try {
    return new TextDecoder(label).decode(bytes);
  } catch (e) {
    return new TextDecoder("utf-8").decode(bytes);
  }
}

/*
 * Parses a whole book. Answers { title, author, html, images }, where images
 * maps a record index to { bytes, type }. Throws an Error whose message is
 * fit for the card.
 */
function vwMobiParse(bytes) {
  if (bytes.length < 78) throw new Error("This file is too short to be a MOBI book.");
  var typeCreator = "";
  for (var i = 60; i < 68; i++) typeCreator += String.fromCharCode(bytes[i]);
  if (typeCreator !== "BOOKMOBI" && typeCreator !== "TEXtREAd") {
    throw new Error("This file does not begin as a MOBI book does.");
  }
  var recordCount = vwMobiU16(bytes, 76);
  if (recordCount === 0 || 78 + recordCount * 8 > bytes.length) {
    throw new Error("This book's record list is damaged.");
  }
  var offsets = [];
  for (var r = 0; r < recordCount; r++) offsets.push(vwMobiU32(bytes, 78 + r * 8));
  function record(index) {
    if (index < 0 || index >= recordCount) return new Uint8Array(0);
    var start = offsets[index];
    var end = index + 1 < recordCount ? offsets[index + 1] : bytes.length;
    if (start > bytes.length || end < start) return new Uint8Array(0);
    return bytes.subarray(start, Math.min(end, bytes.length));
  }

  var header = record(0);
  if (header.length < 16) throw new Error("This book's first record is damaged.");
  var compression = vwMobiU16(header, 0);
  var textRecordCount = vwMobiU16(header, 8);
  var encryption = vwMobiU16(header, 12);
  if (encryption !== 0) {
    throw new Error("This book is under DRM, so Reader cannot open it. " +
      "A copy without DRM will open.");
  }
  if (compression === 17480) {
    throw new Error("This book is packed with HUFF/CDIC compression, " +
      "which Reader does not read yet.");
  }
  if (compression !== 1 && compression !== 2) {
    throw new Error("This book uses a compression Reader does not read.");
  }

  var encoding = 1252;
  var title = "";
  var author = "";
  var firstImage = -1;
  var extraFlags = 0;
  var exth = {};
  var mobiAt = 16;
  if (header.length >= mobiAt + 4 &&
      String.fromCharCode(header[mobiAt], header[mobiAt + 1],
        header[mobiAt + 2], header[mobiAt + 3]) === "MOBI") {
    var mobiLength = vwMobiU32(header, mobiAt + 4);
    if (mobiLength >= 16) encoding = vwMobiU32(header, mobiAt + 12);
    if (mobiLength >= 76) {
      var nameAt = vwMobiU32(header, mobiAt + 68);
      var nameLength = vwMobiU32(header, mobiAt + 72);
      if (nameAt + nameLength <= header.length && nameLength > 0) {
        title = vwMobiDecodeText(header.subarray(nameAt, nameAt + nameLength), encoding);
      }
    }
    if (mobiLength >= 96) firstImage = vwMobiU32(header, mobiAt + 92);
    if (mobiLength >= 228) extraFlags = vwMobiU16(header, mobiAt + 226);
    var exthAt = mobiAt + mobiLength;
    if (exthAt + 12 <= header.length &&
        String.fromCharCode(header[exthAt], header[exthAt + 1],
          header[exthAt + 2], header[exthAt + 3]) === "EXTH") {
      var exthLength = vwMobiU32(header, exthAt + 4);
      var exthCount = vwMobiU32(header, exthAt + 8);
      var at = exthAt + 12;
      var exthEnd = Math.min(header.length, exthAt + exthLength);
      for (var e = 0; e < exthCount && at + 8 <= exthEnd; e++) {
        var recordType = vwMobiU32(header, at);
        var recordLength = vwMobiU32(header, at + 4);
        if (recordLength < 8 || at + recordLength > exthEnd + 4) break;
        exth[recordType] = header.subarray(at + 8, Math.min(at + recordLength, exthEnd));
        at += recordLength;
      }
    }
  }
  if (exth[100]) author = vwMobiDecodeText(exth[100], encoding);
  if (exth[503]) title = vwMobiDecodeText(exth[503], encoding) || title;
  if (exth[201] && exth[201].length >= 4 && firstImage >= 0) {
    // The cover is an image record like any other; nothing to do here, the
    // text points at it where it belongs.
  }

  var chunks = [];
  var total = 0;
  for (var t = 1; t <= textRecordCount && t < recordCount; t++) {
    var raw = record(t);
    var trailing = vwMobiTrailingSize(raw, extraFlags);
    var body = raw.subarray(0, raw.length - trailing);
    var text = compression === 2 ? vwPalmDocDecompress(body) : body;
    chunks.push(text);
    total += text.length;
  }
  var all = new Uint8Array(total);
  var filled = 0;
  chunks.forEach(function (chunk) {
    all.set(chunk, filled);
    filled += chunk.length;
  });
  var html = vwMobiDecodeText(all, encoding);

  var images = {};
  if (firstImage >= 0 && firstImage < recordCount) {
    for (var im = firstImage; im < recordCount; im++) {
      var imageBytes = record(im);
      var kind = vwMobiImageKind(imageBytes);
      if (kind) images[im] = { bytes: imageBytes, type: kind };
    }
  }
  return { title: title, author: author, html: html, images: images, firstImage: firstImage };
}

function vwMobiImageKind(bytes) {
  if (bytes.length < 4) return null;
  if (bytes[0] === 0xFF && bytes[1] === 0xD8) return "image/jpeg";
  if (bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4E && bytes[3] === 0x47) {
    return "image/png";
  }
  if (bytes[0] === 0x47 && bytes[1] === 0x49 && bytes[2] === 0x46) return "image/gif";
  if (bytes[0] === 0x42 && bytes[1] === 0x4D) return "image/bmp";
  return null;
}

if (typeof document !== "undefined" && document.getElementById("content")) {
  vwFetchDoc("buffer")
    .then(function (buffer) {
      var book = vwMobiParse(new Uint8Array(buffer));
      var content = document.getElementById("content");
      var head = "";
      if (book.title || book.author) {
        head = '<div id="book-head">' +
          (book.title ? '<h1 id="book-title"></h1>' : "") +
          (book.author ? '<p id="book-author"></p>' : "") + "</div>";
      }
      content.innerHTML = head + DOMPurify.sanitize(book.html, {
        FORBID_TAGS: ["style", "script", "iframe", "object", "embed", "form"],
        FORBID_ATTR: ["style"],
      });
      var titleEl = document.getElementById("book-title");
      if (titleEl) titleEl.textContent = book.title;
      var authorEl = document.getElementById("book-author");
      if (authorEl) authorEl.textContent = book.author;

      // Pictures: MOBI points at them by record number, in recindex or in a
      // kindle:embed address. Each becomes a blob of the record itself.
      var urls = {};
      function imageUrl(index) {
        var image = book.images[index];
        if (!image) return null;
        if (!urls[index]) {
          urls[index] = URL.createObjectURL(
            new Blob([image.bytes], { type: image.type }));
        }
        return urls[index];
      }
      content.querySelectorAll("img").forEach(function (img) {
        var recindex = img.getAttribute("recindex");
        var src = img.getAttribute("src") || "";
        var embed = /kindle:embed:([0-9A-Za-z]+)/.exec(src);
        var index = -1;
        if (recindex !== null && recindex !== "") {
          index = book.firstImage + parseInt(recindex, 10);
        } else if (embed) {
          index = book.firstImage + parseInt(embed[1], 36);
        }
        var url = index >= 0 ? imageUrl(index) : null;
        if (url) img.setAttribute("src", url);
        else if (!/^(data:|blob:)/.test(src)) img.removeAttribute("src");
        img.removeAttribute("recindex");
      });
      // Links to a byte offset in the book have nowhere to go on this page;
      // the words stay, the jump does not.
      content.querySelectorAll("a").forEach(function (link) {
        var href = link.getAttribute("href") || "";
        if (link.hasAttribute("filepos") || /^#filepos/i.test(href) ||
            /^kindle:/i.test(href)) {
          link.removeAttribute("href");
        }
        link.removeAttribute("filepos");
      });
      content.dir = vwMostlyRightToLeft(content.textContent.slice(0, 4000)) ? "rtl" : "ltr";
      vwStatusDone();
      if (window.vwSpot) vwSpot.keep(function () { return content; });
    })
    .catch(function (e) {
      vwOpenFailed("Could not open this book", String(e && e.message || e));
    });
}
