"use strict";

/*
 * DWG, as far as Reader honestly takes it: the version in the header, and
 * the preview picture AutoCAD saves in the file, at the address the header
 * points to. The drawing itself is in AutoCAD's own binary format, whose
 * full reading is Autodesk's and the Open Design Alliance's libraries, not
 * something Reader copies; a DXF export of the same drawing opens in full.
 */

var VW_DWG_VERSIONS = {
  "AC1002": "AutoCAD 2.5",
  "AC1003": "AutoCAD 2.6",
  "AC1004": "AutoCAD Release 9",
  "AC1006": "AutoCAD Release 10",
  "AC1009": "AutoCAD Release 11/12",
  "AC1010": "AutoCAD Release 13",
  "AC1012": "AutoCAD Release 13",
  "AC1013": "AutoCAD Release 13",
  "AC1014": "AutoCAD Release 14",
  "AC1015": "AutoCAD 2000",
  "AC1018": "AutoCAD 2004",
  "AC1021": "AutoCAD 2007",
  "AC1024": "AutoCAD 2010",
  "AC1027": "AutoCAD 2013",
  "AC1032": "AutoCAD 2018",
};

var VW_DWG_PREVIEW_SENTINEL = [
  0x1F, 0x25, 0x6D, 0x07, 0xD4, 0x36, 0x28, 0x28,
  0x9D, 0x57, 0xCA, 0x3F, 0x9D, 0x44, 0x10, 0x2B,
];

function vwDwgU32(bytes, at) {
  return (bytes[at] | (bytes[at + 1] << 8) | (bytes[at + 2] << 16) |
    (bytes[at + 3] << 24)) >>> 0;
}

/*
 * Parses the header and preview directory. Answers { version, release,
 * codePage, preview }, where preview is { kind, bytes } with kind "png",
 * "bmp" (a whole BMP file, header added) or "wmf", or null where the file
 * carries no preview Reader can show.
 */
function vwDwgParse(bytes) {
  if (bytes.length < 24) throw new Error("This file is too short to be a DWG.");
  var version = String.fromCharCode(bytes[0], bytes[1], bytes[2], bytes[3], bytes[4], bytes[5]);
  if (!/^AC10\d\d$/.test(version)) {
    throw new Error("This file does not begin as a DWG does.");
  }
  var previewAt = vwDwgU32(bytes, 13);
  var codePage = bytes[19] | (bytes[20] << 8);
  var preview = null;
  if (previewAt > 0 && previewAt + 21 <= bytes.length) {
    var sentinelOk = VW_DWG_PREVIEW_SENTINEL.every(function (value, i) {
      return bytes[previewAt + i] === value;
    });
    if (sentinelOk) {
      var count = bytes[previewAt + 20];
      var entries = [];
      for (var i = 0; i < count && i < 32; i++) {
        var at = previewAt + 21 + i * 9;
        if (at + 9 > bytes.length) break;
        entries.push({
          kind: bytes[at],
          offset: vwDwgU32(bytes, at + 1),
          size: vwDwgU32(bytes, at + 5),
        });
      }
      // A PNG over a bitmap over a metafile: the clearest the file offers.
      var order = [6, 2, 3];
      for (var o = 0; o < order.length && !preview; o++) {
        for (var e = 0; e < entries.length; e++) {
          var entry = entries[e];
          if (entry.kind !== order[o]) continue;
          if (entry.offset + entry.size > bytes.length || entry.size === 0) continue;
          var data = bytes.subarray(entry.offset, entry.offset + entry.size);
          if (entry.kind === 6) {
            if (data[0] === 0x89 && data[1] === 0x50) {
              preview = { kind: "png", bytes: data };
            }
          } else if (entry.kind === 2) {
            preview = { kind: "bmp", bytes: vwDwgBmpFile(data) };
          } else if (entry.kind === 3) {
            preview = { kind: "wmf", bytes: data };
          }
          if (preview) break;
        }
      }
    }
  }
  return {
    version: version,
    release: VW_DWG_VERSIONS[version] || "an AutoCAD release Reader does not name",
    codePage: codePage,
    preview: preview,
  };
}

/* A DWG bitmap preview is a DIB: the BMP file header goes in front of it. */
function vwDwgBmpFile(dib) {
  var view = new DataView(dib.buffer, dib.byteOffset, dib.byteLength);
  var headerSize = dib.length >= 4 ? view.getUint32(0, true) : 40;
  var bitCount = dib.length >= 16 ? view.getUint16(14, true) : 24;
  var colorsUsed = dib.length >= 36 ? view.getUint32(32, true) : 0;
  var paletteEntries = bitCount <= 8 ? (colorsUsed || (1 << bitCount)) : 0;
  var pixelAt = 14 + headerSize + paletteEntries * 4;
  var out = new Uint8Array(14 + dib.length);
  out[0] = 0x42; // B
  out[1] = 0x4D; // M
  var outView = new DataView(out.buffer);
  outView.setUint32(2, out.length, true);
  outView.setUint32(10, pixelAt, true);
  out.set(dib, 14);
  return out;
}

function vwDwgShow() {
  var canvas = document.getElementById("drawing");
  var info = document.getElementById("dwg-info");
  var image = document.getElementById("dwg-preview");
  canvas.style.display = "none";
  vwFetchDoc("buffer")
    .then(function (buffer) {
      var dwg = vwDwgParse(new Uint8Array(buffer));
      var heading = document.createElement("div");
      heading.className = "dwg-heading";
      heading.textContent = dwg.release + " drawing (" + dwg.version + ")";
      var note = document.createElement("p");
      note.textContent = dwg.preview
        ? "This is the preview picture saved in the file. The drawing itself " +
          "is in AutoCAD's own format, which Reader cannot draw in full; " +
          "exporting it as DXF from AutoCAD opens the whole drawing here."
        : "This file carries no preview picture, and the drawing itself is " +
          "in AutoCAD's own format, which Reader cannot draw in full. " +
          "Exporting it as DXF from AutoCAD opens the whole drawing here.";
      info.appendChild(heading);
      info.appendChild(note);
      info.hidden = false;
      canvas.setAttribute("data-state", "drawn");
      canvas.setAttribute("data-dwg-version", dwg.version);
      if (!dwg.preview) {
        vwStatusDone();
        return null;
      }
      if (dwg.preview.kind === "wmf" && typeof vwDrawMetafile === "function") {
        return vwDrawMetafile(dwg.preview.bytes.buffer.slice(
          dwg.preview.bytes.byteOffset,
          dwg.preview.bytes.byteOffset + dwg.preview.bytes.byteLength
        )).then(function (url) {
          image.src = url;
          image.hidden = false;
          vwStatusDone();
        }, function () {
          note.textContent = "The preview in this file is a Windows metafile " +
            "Reader could not draw. " + note.textContent;
          vwStatusDone();
        });
      }
      var type = dwg.preview.kind === "png" ? "image/png" : "image/bmp";
      image.src = URL.createObjectURL(new Blob([dwg.preview.bytes], { type: type }));
      image.alt = "Preview of " + vwName;
      image.hidden = false;
      vwStatusDone();
      return null;
    })
    .catch(function (e) {
      vwError("Could not open this drawing", String(e && e.message || e));
    });
}
