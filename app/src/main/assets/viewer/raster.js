"use strict";

/*
 * PSD and TIFF pictures, decoded by Reader's own code to RGBA, since the
 * WebView decodes neither. PSD: the flattened composite Photoshop saves,
 * raw, PackBits or ZIP packed, in RGB, CMYK, Lab, indexed, grey or bitmap.
 * TIFF: strips or tiles, uncompressed, PackBits, LZW or deflate, in the
 * usual photometric kinds, 1 to 32 bits a sample, BigTIFF included.
 *
 * What is refused, by name on the card: a TIFF packed as JPEG or CCITT fax,
 * and a PSD with no flattened composite (Photoshop's "maximize
 * compatibility" off), whose layers Reader does not composite.
 */

var VW_RASTER_MAX_PIXELS = 16 * 1024 * 1024;

function vwRasterStep(width, height) {
  var pixels = width * height;
  if (pixels <= VW_RASTER_MAX_PIXELS) return 1;
  return Math.ceil(Math.sqrt(pixels / VW_RASTER_MAX_PIXELS));
}

function vwPackBitsDecode(bytes, expected) {
  var out = [];
  var i = 0;
  while (i < bytes.length && (expected < 0 || out.length < expected)) {
    var header = bytes[i++];
    if (header < 128) {
      var count = header + 1;
      for (var j = 0; j < count && i < bytes.length; j++) out.push(bytes[i++]);
    } else if (header > 128) {
      var repeats = 257 - header;
      var value = bytes[i++];
      for (var k = 0; k < repeats; k++) out.push(value);
    }
    // 128 is a no-op
  }
  return new Uint8Array(out);
}

function vwInflate(bytes) {
  if (typeof DecompressionStream === "undefined") {
    return Promise.reject(new Error(
      "This picture is ZIP-packed and this phone's WebView cannot unpack it."));
  }
  var stream = new Blob([bytes]).stream()
    .pipeThrough(new DecompressionStream("deflate"));
  return new Response(stream).arrayBuffer().then(function (buffer) {
    return new Uint8Array(buffer);
  });
}

/* One sample to 0..255, from its stored form. */
function vwSampleTo8(value, bits, isFloat) {
  if (isFloat) {
    if (!(value > 0)) return 0;
    if (value >= 1) return 255;
    return Math.round(value * 255);
  }
  if (bits === 8) return value;
  if (bits < 8) return Math.round(value * 255 / ((1 << bits) - 1));
  return Math.min(255, Math.round(value * 255 / (Math.pow(2, bits) - 1)));
}

function vwLabToRgb(l, a, b) {
  // l in 0..100, a and b centred on 0. D50 white, as Photoshop and TIFF use.
  var fy = (l + 16) / 116;
  var fx = fy + a / 500;
  var fz = fy - b / 200;
  function f(t) { return t > 6 / 29 ? t * t * t : 3 * (6 / 29) * (6 / 29) * (t - 16 / 116); }
  var x = 0.96422 * f(fx);
  var y = l > 7.9996 ? Math.pow(fy, 3) : l / 903.3;
  var z = 0.82521 * f(fz);
  // XYZ (D50) to linear sRGB, Bradford-adapted in the matrix.
  var r = 3.1338561 * x - 1.6168667 * y - 0.4906146 * z;
  var g = -0.9787684 * x + 1.9161415 * y + 0.0334540 * z;
  var bl = 0.0719453 * x - 0.2289914 * y + 1.4052427 * z;
  function gamma(v) {
    v = v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(Math.max(v, 0), 1 / 2.4) - 0.055;
    return Math.max(0, Math.min(255, Math.round(v * 255)));
  }
  return [gamma(r), gamma(g), gamma(bl)];
}

function vwCmykToRgb(c, m, y, k) {
  return [
    255 - Math.min(255, c + k),
    255 - Math.min(255, m + k),
    255 - Math.min(255, y + k),
  ];
}

/* ------------------------------------------------------------------ PSD */

function vwPsdDecode(bytes) {
  var view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  function u16(at) { return view.getUint16(at, false); }
  function u32(at) { return view.getUint32(at, false); }
  if (bytes.length < 26 || String.fromCharCode(bytes[0], bytes[1], bytes[2], bytes[3]) !== "8BPS") {
    throw new Error("This file does not begin as a PSD does.");
  }
  var version = u16(4);
  if (version !== 1 && version !== 2) throw new Error("This PSD version is not read.");
  var channels = u16(12);
  var height = u32(14);
  var width = u32(18);
  var depth = u16(22);
  var mode = u16(24);
  if (width === 0 || height === 0 || channels === 0) {
    throw new Error("This PSD has no picture in it.");
  }
  var at = 26;
  var colorDataLength = u32(at);
  at += 4;
  var palette = null;
  if (mode === 2 && colorDataLength >= 768) palette = bytes.subarray(at, at + 768);
  at += colorDataLength;
  if (at + 4 > bytes.length) throw new Error("This PSD ends early.");
  at += 4 + u32(at); // image resources
  if (at + 4 > bytes.length) throw new Error("This PSD ends early.");
  if (version === 2) {
    var layerLength = Number(view.getBigUint64(at, false));
    at += 8 + layerLength;
  } else {
    at += 4 + u32(at); // layer and mask information
  }
  if (at + 2 > bytes.length) {
    throw new Error("This PSD has no flattened picture. " +
      "Saving it with \"maximize compatibility\" on adds one Reader can show.");
  }
  var compression = u16(at);
  at += 2;
  var rowBytes = Math.ceil(width * depth / 8);
  var channelBytes = rowBytes * height;

  function finish(planar) {
    return vwPsdToRgba(planar, width, height, channels, depth, mode, palette, rowBytes);
  }
  if (compression === 0) {
    return Promise.resolve(finish(bytes.subarray(at, at + channelBytes * channels)));
  }
  if (compression === 1) {
    var counts = [];
    var countSize = version === 2 ? 4 : 2;
    for (var i = 0; i < channels * height; i++) {
      counts.push(countSize === 4 ? u32(at + i * 4) : u16(at + i * 2));
    }
    var dataAt = at + counts.length * countSize;
    var planar = new Uint8Array(channelBytes * channels);
    var row = 0;
    for (var c = 0; c < channels; c++) {
      for (var y = 0; y < height; y++, row++) {
        var packed = bytes.subarray(dataAt, dataAt + counts[row]);
        dataAt += counts[row];
        var decoded = vwPackBitsDecode(packed, rowBytes);
        planar.set(decoded.subarray(0, rowBytes), c * channelBytes + y * rowBytes);
      }
    }
    return Promise.resolve(finish(planar));
  }
  if (compression === 2 || compression === 3) {
    return vwInflate(bytes.subarray(at)).then(function (planar) {
      if (compression === 3) vwPsdUndoPrediction(planar, width, height, channels, depth, rowBytes);
      return finish(planar);
    });
  }
  throw new Error("This PSD is packed in a way Reader does not read.");
}

function vwPsdUndoPrediction(planar, width, height, channels, depth, rowBytes) {
  var bytesPerSample = Math.max(1, depth / 8);
  for (var c = 0; c < channels; c++) {
    for (var y = 0; y < height; y++) {
      var rowAt = c * rowBytes * height + y * rowBytes;
      if (depth === 16) {
        for (var x = 1; x < width; x++) {
          var i = rowAt + x * 2;
          var value = (((planar[i] << 8) | planar[i + 1]) +
            ((planar[i - 2] << 8) | planar[i - 1])) & 0xFFFF;
          planar[i] = value >> 8;
          planar[i + 1] = value & 0xFF;
        }
      } else if (depth === 8) {
        for (var x8 = 1; x8 < width; x8++) {
          planar[rowAt + x8] = (planar[rowAt + x8] + planar[rowAt + x8 - 1]) & 0xFF;
        }
      } else if (depth === 32) {
        // Float prediction is byte-wise in Photoshop's writing of it.
        for (var xb = bytesPerSample; xb < rowBytes; xb++) {
          planar[rowAt + xb] = (planar[rowAt + xb] + planar[rowAt + xb - bytesPerSample]) & 0xFF;
        }
      }
    }
  }
}

function vwPsdSample(planar, channel, x, y, width, height, depth, rowBytes) {
  var channelAt = channel * rowBytes * height + y * rowBytes;
  if (depth === 1) {
    var byte = planar[channelAt + (x >> 3)] || 0;
    return (byte >> (7 - (x & 7))) & 1;
  }
  if (depth === 8) return planar[channelAt + x] || 0;
  if (depth === 16) {
    var i = channelAt + x * 2;
    return ((planar[i] << 8) | planar[i + 1]) >>> 0;
  }
  if (depth === 32) {
    var view = new DataView(planar.buffer, planar.byteOffset, planar.byteLength);
    return view.getFloat32(channelAt + x * 4, false);
  }
  return 0;
}

function vwPsdToRgba(planar, width, height, channels, depth, mode, palette, rowBytes) {
  var step = vwRasterStep(width, height);
  var outWidth = Math.ceil(width / step);
  var outHeight = Math.ceil(height / step);
  var rgba = new Uint8ClampedArray(outWidth * outHeight * 4);
  var isFloat = depth === 32;
  function sample(channel, x, y) {
    return vwSampleTo8(vwPsdSample(planar, channel, x, y, width, height, depth, rowBytes),
      depth, isFloat);
  }
  for (var oy = 0; oy < outHeight; oy++) {
    var y = oy * step;
    for (var ox = 0; ox < outWidth; ox++) {
      var x = ox * step;
      var at = (oy * outWidth + ox) * 4;
      var r = 0, g = 0, b = 0, a = 255;
      if (mode === 3 || (mode === 7 && channels >= 3)) {
        r = sample(0, x, y); g = sample(1, x, y); b = sample(2, x, y);
        if (channels >= 4) a = sample(3, x, y);
      } else if (mode === 4) {
        // CMYK is stored inverted: 255 is no ink.
        var rgb = vwCmykToRgb(255 - sample(0, x, y), 255 - sample(1, x, y),
          255 - sample(2, x, y), 255 - sample(3, x, y));
        r = rgb[0]; g = rgb[1]; b = rgb[2];
        if (channels >= 5) a = sample(4, x, y);
      } else if (mode === 9) {
        var lab = vwLabToRgb(sample(0, x, y) * 100 / 255,
          sample(1, x, y) - 128, sample(2, x, y) - 128);
        r = lab[0]; g = lab[1]; b = lab[2];
        if (channels >= 4) a = sample(3, x, y);
      } else if (mode === 2 && palette) {
        var index = sample(0, x, y);
        r = palette[index]; g = palette[256 + index]; b = palette[512 + index];
        if (channels >= 2) a = sample(1, x, y);
      } else {
        // Bitmap, greyscale, duotone, and anything else with one channel.
        var grey = sample(0, x, y);
        if (mode === 0) grey = grey ? 255 : 0;
        r = g = b = grey;
        if (channels >= 2 && mode !== 0) a = sample(1, x, y);
      }
      rgba[at] = r; rgba[at + 1] = g; rgba[at + 2] = b; rgba[at + 3] = a;
    }
  }
  return {
    width: outWidth, height: outHeight, rgba: rgba,
    sourceWidth: width, sourceHeight: height,
    note: step > 1 ? "shown at 1/" + step + " size" : "",
  };
}

/* ----------------------------------------------------------------- TIFF */

function vwTiffLzwDecode(bytes, expected) {
  var out = [];
  var bitAt = 0;
  var totalBits = bytes.length * 8;
  function code(width) {
    if (bitAt + width > totalBits) return -1;
    var value = 0;
    for (var i = 0; i < width; i++) {
      var byte = bytes[(bitAt + i) >> 3];
      value = (value << 1) | ((byte >> (7 - ((bitAt + i) & 7))) & 1);
    }
    bitAt += width;
    return value;
  }
  var table;
  var width;
  var nextCode;
  function reset() {
    table = [];
    for (var i = 0; i < 256; i++) table.push([i]);
    table.push(null); // 256 clear
    table.push(null); // 257 end
    width = 9;
    nextCode = 258;
  }
  reset();
  var previous = null;
  while (expected < 0 || out.length < expected) {
    var value = code(width);
    if (value < 0 || value === 257) break;
    if (value === 256) {
      reset();
      previous = null;
      continue;
    }
    var entry;
    if (table[value]) entry = table[value];
    else if (value === nextCode && previous) entry = previous.concat(previous[0]);
    else throw new Error("This TIFF's LZW data is damaged.");
    for (var j = 0; j < entry.length; j++) out.push(entry[j]);
    if (previous) {
      table[nextCode++] = previous.concat(entry[0]);
      // TIFF grows the code a code early, unlike GIF.
      if (nextCode + 1 >= (1 << width) && width < 12) width++;
    }
    previous = entry;
  }
  return new Uint8Array(out);
}

var VW_TIFF_TYPE_SIZES = { 1: 1, 2: 1, 3: 2, 4: 4, 5: 8, 6: 1, 7: 1, 8: 2, 9: 4, 10: 8, 11: 4, 12: 8, 16: 8, 17: 8, 18: 8 };

function vwTiffDecode(bytes) {
  if (bytes.length < 8) throw new Error("This file is too short to be a TIFF.");
  var little;
  if (bytes[0] === 0x49 && bytes[1] === 0x49) little = true;
  else if (bytes[0] === 0x4D && bytes[1] === 0x4D) little = false;
  else throw new Error("This file does not begin as a TIFF does.");
  var view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  function u16(at) { return view.getUint16(at, little); }
  function u32(at) { return view.getUint32(at, little); }
  var magic = u16(2);
  var big = magic === 43;
  if (magic !== 42 && !big) throw new Error("This file does not begin as a TIFF does.");
  var ifdAt = big ? Number(view.getBigUint64(8, little)) : u32(4);
  if (ifdAt <= 0 || ifdAt >= bytes.length) throw new Error("This TIFF's directory is damaged.");

  var tags = {};
  var entryCount = big ? Number(view.getBigUint64(ifdAt, little)) : u16(ifdAt);
  var entrySize = big ? 20 : 12;
  var entriesAt = ifdAt + (big ? 8 : 2);
  for (var i = 0; i < entryCount; i++) {
    var at = entriesAt + i * entrySize;
    if (at + entrySize > bytes.length) break;
    var tagId = u16(at);
    var type = u16(at + 2);
    var count = big ? Number(view.getBigUint64(at + 4, little)) : u32(at + 4);
    var valueAt = at + (big ? 12 : 8);
    var valueSize = (VW_TIFF_TYPE_SIZES[type] || 1) * count;
    var inlineSize = big ? 8 : 4;
    var dataAt = valueSize <= inlineSize ? valueAt
      : (big ? Number(view.getBigUint64(valueAt, little)) : u32(valueAt));
    var values = [];
    for (var v = 0; v < Math.min(count, 100000); v++) {
      var p = dataAt + v * (VW_TIFF_TYPE_SIZES[type] || 1);
      if (p >= bytes.length) break;
      if (type === 3 || type === 8) values.push(u16(p));
      else if (type === 4 || type === 9) values.push(u32(p));
      else if (type === 16 || type === 17 || type === 18) {
        values.push(Number(view.getBigUint64(p, little)));
      } else if (type === 11) values.push(view.getFloat32(p, little));
      else if (type === 12) values.push(view.getFloat64(p, little));
      else if (type === 5 || type === 10) {
        var denominator = u32(p + 4);
        values.push(denominator ? u32(p) / denominator : 0);
      } else values.push(bytes[p]);
    }
    tags[tagId] = values;
  }
  function tag(id, fallback) {
    return tags[id] && tags[id].length ? tags[id][0] : fallback;
  }
  var width = tag(256, 0);
  var height = tag(257, 0);
  if (!width || !height) throw new Error("This TIFF has no picture size.");
  var bitsList = tags[258] || [1];
  var compression = tag(259, 1);
  var photometric = tag(262, 1);
  var samples = tag(277, 1);
  var planar = tag(284, 1);
  var predictor = tag(317, 1);
  var sampleFormat = (tags[339] || [1])[0];
  var colorMap = tags[320] || null;

  var segments = [];
  var tileWidth = tag(322, 0);
  var tileHeight = tag(323, 0);
  if (tileWidth && tileHeight && tags[324]) {
    var tilesAcross = Math.ceil(width / tileWidth);
    var tilesDown = Math.ceil(height / tileHeight);
    var perChannel = tilesAcross * tilesDown;
    tags[324].forEach(function (offset, index) {
      var channel = planar === 2 ? Math.floor(index / perChannel) : -1;
      var within = planar === 2 ? index % perChannel : index;
      segments.push({
        x: (within % tilesAcross) * tileWidth,
        y: Math.floor(within / tilesAcross) * tileHeight,
        width: tileWidth, height: tileHeight, channel: channel,
        offset: offset, byteCount: (tags[325] || [])[index] || 0,
      });
    });
  } else if (tags[273]) {
    var rowsPerStrip = tag(278, height);
    var stripsPerChannel = Math.ceil(height / rowsPerStrip);
    tags[273].forEach(function (offset, index) {
      var channel = planar === 2 ? Math.floor(index / stripsPerChannel) : -1;
      var within = planar === 2 ? index % stripsPerChannel : index;
      segments.push({
        x: 0, y: within * rowsPerStrip,
        width: width, height: Math.min(rowsPerStrip, height - within * rowsPerStrip),
        channel: channel, offset: offset,
        byteCount: (tags[279] || [])[index] || 0,
      });
    });
  } else {
    throw new Error("This TIFF holds no picture data Reader can find.");
  }

  var jobs = segments.map(function (segment) {
    var packed = bytes.subarray(segment.offset,
      Math.min(bytes.length, segment.offset + segment.byteCount));
    var channelsHere = planar === 2 ? 1 : samples;
    var expected = Math.ceil(segment.width * channelsHere * bitsList[0] / 8) * segment.height;
    var decoded;
    if (compression === 1) decoded = Promise.resolve(packed);
    else if (compression === 32773) decoded = Promise.resolve(vwPackBitsDecode(packed, expected));
    else if (compression === 5) decoded = Promise.resolve(vwTiffLzwDecode(packed, expected));
    else if (compression === 8 || compression === 32946) decoded = vwInflate(packed);
    else if (compression === 7 || compression === 6) {
      throw new Error("This TIFF is packed as JPEG, which Reader does not unpack.");
    } else if (compression === 3 || compression === 4) {
      throw new Error("This TIFF is packed as CCITT fax, which Reader does not unpack.");
    } else {
      throw new Error("This TIFF is packed in a way Reader does not read (" + compression + ").");
    }
    return decoded.then(function (data) {
      segment.data = data;
      vwTiffUndoPredictor(segment, predictor, samples, planar, bitsList[0], little);
      return segment;
    });
  });

  return Promise.all(jobs).then(function () {
    return vwTiffToRgba(segments, {
      width: width, height: height, bits: bitsList, samples: samples,
      planar: planar, photometric: photometric, colorMap: colorMap,
      sampleFormat: sampleFormat, little: little,
    });
  });
}

function vwTiffUndoPredictor(segment, predictor, samples, planar, bits, little) {
  if (predictor !== 2 && predictor !== 3) return;
  var channelsHere = planar === 2 ? 1 : samples;
  var rowBytes = Math.ceil(segment.width * channelsHere * bits / 8);
  var data = segment.data;
  if (predictor === 3) {
    var bytesPerSample = Math.max(1, bits / 8);
    for (var y = 0; y < segment.height; y++) {
      var rowAt = y * rowBytes;
      var i;
      for (i = channelsHere; i < rowBytes; i++) {
        data[rowAt + i] = (data[rowAt + i] + data[rowAt + i - channelsHere]) & 0xFF;
      }
      var copy = data.slice(rowAt, rowAt + rowBytes);
      var count = segment.width * channelsHere;
      for (i = 0; i < count; i++) {
        for (var b = 0; b < bytesPerSample; b++) {
          data[rowAt + i * bytesPerSample + b] = copy[b * count + i];
        }
      }
    }
    return;
  }
  // Horizontal differencing, sample by sample.
  if (bits === 8) {
    for (var y8 = 0; y8 < segment.height; y8++) {
      var at8 = y8 * rowBytes;
      for (var i8 = channelsHere; i8 < rowBytes; i8++) {
        data[at8 + i8] = (data[at8 + i8] + data[at8 + i8 - channelsHere]) & 0xFF;
      }
    }
  } else if (bits === 16) {
    var view = new DataView(data.buffer, data.byteOffset, data.byteLength);
    var perRow = segment.width * channelsHere;
    for (var y16 = 0; y16 < segment.height; y16++) {
      for (var i16 = channelsHere; i16 < perRow; i16++) {
        var p = (y16 * perRow + i16) * 2;
        var q = (y16 * perRow + i16 - channelsHere) * 2;
        if (p + 2 <= data.length) {
          view.setUint16(p, (view.getUint16(p, little) + view.getUint16(q, little)) & 0xFFFF, little);
        }
      }
    }
  } else if (bits === 32) {
    var view32 = new DataView(data.buffer, data.byteOffset, data.byteLength);
    var perRow32 = segment.width * channelsHere;
    for (var y32 = 0; y32 < segment.height; y32++) {
      for (var i32 = channelsHere; i32 < perRow32; i32++) {
        var p32 = (y32 * perRow32 + i32) * 4;
        var q32 = (y32 * perRow32 + i32 - channelsHere) * 4;
        if (p32 + 4 <= data.length) {
          view32.setUint32(p32,
            (view32.getUint32(p32, little) + view32.getUint32(q32, little)) >>> 0, little);
        }
      }
    }
  }
}

function vwTiffSample(segment, info, x, y, component) {
  var bits = info.bits[Math.min(component, info.bits.length - 1)] || 8;
  var channelsHere = info.planar === 2 ? 1 : info.samples;
  var localX = x - segment.x;
  var localY = y - segment.y;
  var rowBytes = Math.ceil(segment.width * channelsHere * bits / 8);
  var data = segment.data;
  var isFloat = info.sampleFormat === 3;
  if (bits < 8) {
    var sampleIndex = localX * channelsHere + (info.planar === 2 ? 0 : component);
    var bitAt = localY * rowBytes * 8 + sampleIndex * bits;
    var value = 0;
    for (var i = 0; i < bits; i++) {
      var byte = data[(bitAt + i) >> 3] || 0;
      value = (value << 1) | ((byte >> (7 - ((bitAt + i) & 7))) & 1);
    }
    return vwSampleTo8(value, bits, false);
  }
  var bytesPerSample = bits / 8;
  var at = localY * rowBytes +
    (localX * channelsHere + (info.planar === 2 ? 0 : component)) * bytesPerSample;
  var view = new DataView(data.buffer, data.byteOffset, data.byteLength);
  var raw;
  if (bits === 8) raw = data[at] || 0;
  else if (bits === 16) raw = at + 2 <= data.length ? view.getUint16(at, info.little) : 0;
  else if (bits === 32) {
    raw = at + 4 <= data.length
      ? (isFloat ? view.getFloat32(at, info.little) : view.getUint32(at, info.little))
      : 0;
  } else if (bits === 64) {
    raw = at + 8 <= data.length ? view.getFloat64(at, info.little) : 0;
    return vwSampleTo8(raw, 32, true);
  } else raw = 0;
  return vwSampleTo8(raw, bits, isFloat);
}

function vwTiffToRgba(segments, info) {
  var step = vwRasterStep(info.width, info.height);
  var outWidth = Math.ceil(info.width / step);
  var outHeight = Math.ceil(info.height / step);
  var rgba = new Uint8ClampedArray(outWidth * outHeight * 4);
  // Segments by the place they cover, so a pixel finds its own quickly.
  function segmentFor(x, y, component) {
    for (var i = 0; i < segments.length; i++) {
      var segment = segments[i];
      if (x >= segment.x && x < segment.x + segment.width &&
          y >= segment.y && y < segment.y + segment.height &&
          (segment.channel < 0 || segment.channel === component)) {
        return segment;
      }
    }
    return null;
  }
  function sample(x, y, component) {
    var segment = segmentFor(x, y, component);
    return segment ? vwTiffSample(segment, info, x, y, component) : 0;
  }
  for (var oy = 0; oy < outHeight; oy++) {
    var y = oy * step;
    for (var ox = 0; ox < outWidth; ox++) {
      var x = ox * step;
      var at = (oy * outWidth + ox) * 4;
      var r = 0, g = 0, b = 0, a = 255;
      var photo = info.photometric;
      if (photo === 2 || (photo === 6 && info.samples >= 3)) {
        if (photo === 6) {
          var yy = sample(x, y, 0), cb = sample(x, y, 1) - 128, cr = sample(x, y, 2) - 128;
          r = yy + 1.402 * cr;
          g = yy - 0.34414 * cb - 0.71414 * cr;
          b = yy + 1.772 * cb;
        } else {
          r = sample(x, y, 0); g = sample(x, y, 1); b = sample(x, y, 2);
        }
        if (info.samples >= 4) a = sample(x, y, 3);
      } else if (photo === 5) {
        var rgb = vwCmykToRgb(sample(x, y, 0), sample(x, y, 1),
          sample(x, y, 2), sample(x, y, 3));
        r = rgb[0]; g = rgb[1]; b = rgb[2];
        if (info.samples >= 5) a = sample(x, y, 4);
      } else if (photo === 8) {
        var lab = vwLabToRgb(sample(x, y, 0) * 100 / 255,
          sample(x, y, 1) - 128, sample(x, y, 2) - 128);
        r = lab[0]; g = lab[1]; b = lab[2];
        if (info.samples >= 4) a = sample(x, y, 3);
      } else if (photo === 3 && info.colorMap) {
        var bits0 = info.bits[0] || 8;
        var index = bits0 < 8
          ? Math.round(sample(x, y, 0) * ((1 << bits0) - 1) / 255)
          : sample(x, y, 0);
        var entries = info.colorMap.length / 3;
        var scale = info.colorMap.some(function (v) { return v > 255; }) ? 257 : 1;
        r = (info.colorMap[index] || 0) / scale;
        g = (info.colorMap[entries + index] || 0) / scale;
        b = (info.colorMap[entries * 2 + index] || 0) / scale;
        if (info.samples >= 2) a = sample(x, y, 1);
      } else {
        var grey = sample(x, y, 0);
        if (photo === 0) grey = 255 - grey;
        r = g = b = grey;
        if (info.samples >= 2) a = sample(x, y, 1);
      }
      rgba[at] = r; rgba[at + 1] = g; rgba[at + 2] = b; rgba[at + 3] = a;
    }
  }
  return {
    width: outWidth, height: outHeight, rgba: rgba,
    sourceWidth: info.width, sourceHeight: info.height,
    note: step > 1 ? "shown at 1/" + step + " size" : "",
  };
}

function vwRasterDecode(bytes, ext) {
  var isPsd = bytes.length >= 4 &&
    String.fromCharCode(bytes[0], bytes[1], bytes[2], bytes[3]) === "8BPS";
  if (isPsd || ext === "psd") return vwPsdDecode(bytes);
  return vwTiffDecode(bytes);
}

if (typeof document !== "undefined" && document.getElementById("img")) {
  var rasterImg = document.getElementById("img");
  rasterImg.alt = vwName;
  vwFetchDoc("buffer")
    .then(function (buffer) {
      return vwRasterDecode(new Uint8Array(buffer), vwExt);
    })
    .then(function (picture) {
      var canvas = document.createElement("canvas");
      canvas.width = picture.width;
      canvas.height = picture.height;
      var context = canvas.getContext("2d");
      context.putImageData(
        new ImageData(picture.rgba, picture.width, picture.height), 0, 0);
      document.getElementById("size").textContent =
        picture.sourceWidth + " × " + picture.sourceHeight +
        (picture.note ? ", " + picture.note : "");
      return new Promise(function (resolve) {
        canvas.toBlob(function (blob) {
          rasterImg.src = URL.createObjectURL(blob);
          resolve();
        }, "image/png");
      });
    })
    .then(function () { vwStatusDone(); })
    .catch(function (e) {
      vwOpenFailed("Could not display this image", String(e && e.message || e));
    });
}
