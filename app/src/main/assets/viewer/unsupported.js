document.getElementById("fname").textContent = vwName;
document.getElementById("asText").addEventListener("click", function () {
  location.replace(
    "text.html?name=" + encodeURIComponent(vwName) + "&ext=" + encodeURIComponent(vwExt)
  );
});

/* Metadata view for formats without a full renderer: tar listing, archive and
   image/book/CAD headers, so the file still opens with useful information. */
(function () {
  var meta = document.getElementById("meta");
  var ext = (window.vwExt || "").toLowerCase();
  var known = ["tar","tgz","gz","bz2","xz","rar","7z","mobi","azw","azw3","psd","tif","tiff","dwg","glb","iso","dmg","exe","msi","deb","rpm"];
  if (known.indexOf(ext) < 0 || !window.vwDocUrl) return;
  fetch(vwDocUrl(), {headers:{Range:"bytes=0-1048575"}}).then(function (r) { return r.arrayBuffer(); }).then(function(buf){ return buf.slice(0,1048576); }).then(function (buf) {
    var b = new Uint8Array(buf), lines = [];
    lines.push("Format: ." + ext + "   Header read: " + b.length + " bytes");
    function ascii(a, n) { return String.fromCharCode.apply(null, b.slice(a, a + n)).replace(/\0.*$/, ""); }
    if (ext === "tar" || ext === "tgz") {
      lines.push("", "Contents:");
      var off = 0, count = 0;
      while (off + 512 <= b.length && count < 200) {
        var name = ascii(off, 100); if (!name) break;
        var size = parseInt(ascii(off + 124, 12).trim() || "0", 8) || 0;
        lines.push(name + "  (" + size + " bytes)");
        off += 512 + Math.ceil(size / 512) * 512; count++;
      }
      if (!count) lines.push("(compressed or unreadable tar header)");
    } else if (ext === "psd") {
      var dv = new DataView(buf);
      if (ascii(0, 4) === "8BPS") lines.push("Photoshop document",
        "Channels: " + dv.getUint16(12), "Height: " + dv.getUint32(14) + " px",
        "Width: " + dv.getUint32(18) + " px", "Depth: " + dv.getUint16(22) + " bit");
    } else if (ext === "tif" || ext === "tiff") {
      lines.push("TIFF image", "Byte order: " + ascii(0, 2));
    } else if (ext === "dwg") {
      lines.push("AutoCAD drawing", "Version code: " + ascii(0, 6));
    } else if (ext === "mobi" || ext === "azw" || ext === "azw3") {
      lines.push("Kindle/Mobipocket book", "Header: " + ascii(60, 8));
    } else if (ext === "rar") {
      lines.push("RAR archive. Listing needs a RAR decoder, not included offline.");
    } else if (ext === "7z") {
      lines.push("7-Zip archive. Listing needs a 7z decoder, not included offline.");
    } else {
      lines.push("Recognized format. Full rendering is not available offline yet.");
    }
    meta.textContent = lines.join("\n");
  }).catch(function () {});
})();
