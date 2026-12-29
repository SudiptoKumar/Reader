"use strict";

/*
 * GLB, the binary glTF a model is shared as, read by Reader's own parser
 * into the triangles model.js draws: the JSON scene, the binary buffer, node
 * transforms, and each material's base colour. Skins are drawn in their bind
 * pose and animations are not played; textures are not sampled, so a model
 * whose colour is all in its texture shows in its material's base colour.
 */

function vwGlbMatrixMultiply(a, b) {
  var out = new Array(16);
  for (var column = 0; column < 4; column++) {
    for (var row = 0; row < 4; row++) {
      var sum = 0;
      for (var k = 0; k < 4; k++) sum += a[k * 4 + row] * b[column * 4 + k];
      out[column * 4 + row] = sum;
    }
  }
  return out;
}

function vwGlbNodeMatrix(node) {
  if (node.matrix) return node.matrix.slice();
  var t = node.translation || [0, 0, 0];
  var q = node.rotation || [0, 0, 0, 1];
  var s = node.scale || [1, 1, 1];
  var x = q[0], y = q[1], z = q[2], w = q[3];
  var rotation = [
    1 - 2 * (y * y + z * z), 2 * (x * y + z * w), 2 * (x * z - y * w), 0,
    2 * (x * y - z * w), 1 - 2 * (x * x + z * z), 2 * (y * z + x * w), 0,
    2 * (x * z + y * w), 2 * (y * z - x * w), 1 - 2 * (x * x + y * y), 0,
    0, 0, 0, 1,
  ];
  var scale = [s[0], 0, 0, 0, 0, s[1], 0, 0, 0, 0, s[2], 0, 0, 0, 0, 1];
  var move = [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, t[0], t[1], t[2], 1];
  return vwGlbMatrixMultiply(move, vwGlbMatrixMultiply(rotation, scale));
}

function vwGlbTransform(m, p) {
  return [
    m[0] * p[0] + m[4] * p[1] + m[8] * p[2] + m[12],
    m[1] * p[0] + m[5] * p[1] + m[9] * p[2] + m[13],
    m[2] * p[0] + m[6] * p[1] + m[10] * p[2] + m[14],
  ];
}

/*
 * Reads a GLB, calling onTriangle(ax, ay, az, bx, by, bz, cx, cy, cz, colour)
 * for each triangle, in the Z-up terms model.js draws in. Colour is
 * [r, g, b] in 0..255, or null for the model's clay. Answers
 * { triangles, skipped }.
 */
function vwGlbRead(bytes, onTriangle) {
  var view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  if (bytes.length < 20 ||
      String.fromCharCode(bytes[0], bytes[1], bytes[2], bytes[3]) !== "glTF") {
    throw new Error("This file does not begin as a GLB does.");
  }
  var version = view.getUint32(4, true);
  if (version !== 2) throw new Error("This GLB is version " + version + "; Reader reads version 2.");
  var json = null;
  var binary = null;
  var at = 12;
  while (at + 8 <= bytes.length) {
    var chunkLength = view.getUint32(at, true);
    var chunkType = view.getUint32(at + 4, true);
    var chunk = bytes.subarray(at + 8, Math.min(bytes.length, at + 8 + chunkLength));
    if (chunkType === 0x4E4F534A) { // JSON
      json = JSON.parse(new TextDecoder("utf-8").decode(chunk));
    } else if (chunkType === 0x004E4942) { // BIN\0
      binary = chunk;
    }
    at += 8 + chunkLength;
  }
  if (!json) throw new Error("This GLB has no scene in it.");
  if (json.buffers && json.buffers.some(function (buffer) { return buffer.uri; })) {
    throw new Error("This model keeps its geometry in a separate file, " +
      "which Reader was not given.");
  }
  binary = binary || new Uint8Array(0);
  var binaryView = new DataView(binary.buffer, binary.byteOffset, binary.byteLength);

  var componentSizes = { 5120: 1, 5121: 1, 5122: 2, 5123: 2, 5125: 4, 5126: 4 };
  var typeCounts = { SCALAR: 1, VEC2: 2, VEC3: 3, VEC4: 4, MAT4: 16 };

  function accessor(index) {
    var spec = (json.accessors || [])[index];
    if (!spec) throw new Error("This model's geometry is damaged.");
    if (spec.sparse) throw new Error("This model uses sparse geometry, which Reader does not read.");
    var bufferView = (json.bufferViews || [])[spec.bufferView];
    if (!bufferView) throw new Error("This model's geometry is damaged.");
    var components = typeCounts[spec.type] || 1;
    var componentSize = componentSizes[spec.componentType] || 4;
    var stride = bufferView.byteStride || components * componentSize;
    var start = (bufferView.byteOffset || 0) + (spec.byteOffset || 0);
    return {
      count: spec.count,
      components: components,
      get: function (i, component) {
        var p = start + i * stride + component * componentSize;
        if (p + componentSize > binary.length) return 0;
        var value;
        switch (spec.componentType) {
          case 5120: value = binaryView.getInt8(p); break;
          case 5121: value = binaryView.getUint8(p); break;
          case 5122: value = binaryView.getInt16(p, true); break;
          case 5123: value = binaryView.getUint16(p, true); break;
          case 5125: value = binaryView.getUint32(p, true); break;
          default: value = binaryView.getFloat32(p, true);
        }
        if (spec.normalized && spec.componentType !== 5126) {
          var max = { 5120: 127, 5121: 255, 5122: 32767, 5123: 65535 }[spec.componentType];
          if (max) value = Math.max(value / max, spec.componentType === 5120 || spec.componentType === 5122 ? -1 : 0);
        }
        return value;
      },
    };
  }

  var triangles = 0;
  var skipped = 0;

  function drawPrimitive(primitive, matrix) {
    var mode = primitive.mode === undefined ? 4 : primitive.mode;
    if (mode !== 4 && mode !== 5 && mode !== 6) {
      skipped++;
      return;
    }
    if (!primitive.attributes || primitive.attributes.POSITION === undefined) {
      skipped++;
      return;
    }
    var positions = accessor(primitive.attributes.POSITION);
    var colours = primitive.attributes.COLOR_0 !== undefined
      ? accessor(primitive.attributes.COLOR_0) : null;
    var material = primitive.material !== undefined
      ? (json.materials || [])[primitive.material] : null;
    var base = material && material.pbrMetallicRoughness &&
      material.pbrMetallicRoughness.baseColorFactor;
    var colour = base
      ? [Math.round(base[0] * 255), Math.round(base[1] * 255), Math.round(base[2] * 255)]
      : null;

    var indexes;
    if (primitive.indices !== undefined) {
      var indexAccessor = accessor(primitive.indices);
      indexes = [];
      for (var i = 0; i < indexAccessor.count; i++) indexes.push(indexAccessor.get(i, 0));
    } else {
      indexes = [];
      for (var j = 0; j < positions.count; j++) indexes.push(j);
    }
    function point(index) {
      var p = vwGlbTransform(matrix, [
        positions.get(index, 0), positions.get(index, 1), positions.get(index, 2),
      ]);
      // glTF is Y-up; the model page is Z-up, as a slicer is.
      return [p[0], -p[2], p[1]];
    }
    function triangleColour(a, b, c) {
      if (!colours) return colour;
      var mixed = [0, 0, 0];
      [a, b, c].forEach(function (index) {
        for (var k = 0; k < 3; k++) mixed[k] += colours.get(index, k) / 3;
      });
      var baseColour = colour || [255, 255, 255];
      return [0, 1, 2].map(function (k) {
        return Math.max(0, Math.min(255, Math.round(baseColour[k] * mixed[k])));
      });
    }
    function emit(a, b, c) {
      var pa = point(a), pb = point(b), pc = point(c);
      onTriangle(pa[0], pa[1], pa[2], pb[0], pb[1], pb[2], pc[0], pc[1], pc[2],
        triangleColour(a, b, c));
      triangles++;
    }
    if (mode === 4) {
      for (var t = 0; t + 2 < indexes.length; t += 3) {
        emit(indexes[t], indexes[t + 1], indexes[t + 2]);
      }
    } else if (mode === 5) {
      for (var s = 0; s + 2 < indexes.length; s++) {
        if (s % 2 === 0) emit(indexes[s], indexes[s + 1], indexes[s + 2]);
        else emit(indexes[s + 1], indexes[s], indexes[s + 2]);
      }
    } else {
      for (var f = 1; f + 1 < indexes.length; f++) {
        emit(indexes[0], indexes[f], indexes[f + 1]);
      }
    }
  }

  var identity = [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1];
  function drawNode(index, parent) {
    var node = (json.nodes || [])[index];
    if (!node) return;
    var matrix = vwGlbMatrixMultiply(parent, vwGlbNodeMatrix(node));
    if (node.mesh !== undefined) {
      var mesh = (json.meshes || [])[node.mesh];
      if (mesh) {
        (mesh.primitives || []).forEach(function (primitive) {
          drawPrimitive(primitive, matrix);
        });
      }
    }
    (node.children || []).forEach(function (child) { drawNode(child, matrix); });
  }
  var scene = (json.scenes || [])[json.scene || 0];
  if (scene && scene.nodes) {
    scene.nodes.forEach(function (node) { drawNode(node, identity); });
  } else if (json.meshes) {
    json.meshes.forEach(function (mesh) {
      (mesh.primitives || []).forEach(function (primitive) {
        drawPrimitive(primitive, identity);
      });
    });
  }
  return { triangles: triangles, skipped: skipped };
}
