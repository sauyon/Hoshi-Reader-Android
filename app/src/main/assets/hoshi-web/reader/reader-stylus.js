(function(global) {
  'use strict';

  function isFurigana(node) {
    if (global.hoshiSelection && typeof global.hoshiSelection.isFurigana === 'function') {
      return global.hoshiSelection.isFurigana(node);
    }
    var el = node && node.nodeType === Node.TEXT_NODE ? node.parentElement : node;
    return !!(el && el.closest && el.closest('rt, rp'));
  }

  function isVertical() {
    if (global.hoshiSelection && typeof global.hoshiSelection.isVertical === 'function') {
      return !!global.hoshiSelection.isVertical();
    }
    return global.getComputedStyle(document.body).writingMode === 'vertical-rl';
  }

  function contentViewport() {
    if (global.hoshiSelection && typeof global.hoshiSelection.contentViewport === 'function') {
      return global.hoshiSelection.contentViewport();
    }
    return { left: 0, top: 0, right: global.innerWidth, bottom: global.innerHeight };
  }

  function nextCodePointOffset(text, offset) {
    if (offset >= text.length) return text.length;
    var cp = text.codePointAt(offset);
    return offset + (cp !== undefined && cp > 0xffff ? 2 : 1);
  }

  function rectsIntersect(a, b, pad) {
    var p = pad || 0;
    return a.right >= b.left - p &&
      a.left <= b.right + p &&
      a.bottom >= b.top - p &&
      a.top <= b.bottom + p;
  }

  function pointInPolygon(px, py, polygon) {
    var inside = false;
    for (var i = 0, j = polygon.length - 1; i < polygon.length; j = i++) {
      var xi = polygon[i].x, yi = polygon[i].y;
      var xj = polygon[j].x, yj = polygon[j].y;
      var intersect = ((yi > py) !== (yj > py)) &&
        (px < ((xj - xi) * (py - yi)) / ((yj - yi) || 1e-6) + xi);
      if (intersect) inside = !inside;
    }
    return inside;
  }

  function distancePointToSegment(px, py, ax, ay, bx, by) {
    var dx = bx - ax;
    var dy = by - ay;
    var lenSq = dx * dx + dy * dy;
    if (lenSq <= 1e-6) return Math.hypot(px - ax, py - ay);
    var t = Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / lenSq));
    return Math.hypot(px - (ax + t * dx), py - (ay + t * dy));
  }

  function distanceToRect(px, py, rect) {
    var dx = 0;
    if (px < rect.left) dx = rect.left - px;
    else if (px > rect.right) dx = px - rect.right;
    var dy = 0;
    if (py < rect.top) dy = rect.top - py;
    else if (py > rect.bottom) dy = py - rect.bottom;
    return Math.hypot(dx, dy);
  }

  function strokeIntersectsRect(points, rect, pad) {
    var expanded = {
      left: rect.left - pad,
      top: rect.top - pad,
      right: rect.right + pad,
      bottom: rect.bottom + pad
    };
    for (var i = 0; i < points.length; i++) {
      var p = points[i];
      if (p.x >= expanded.left && p.x <= expanded.right &&
          p.y >= expanded.top && p.y <= expanded.bottom) {
        return true;
      }
      if (i > 0) {
        var prev = points[i - 1];
        // Sample segment midpoint & quarters for fast reliable intersection against narrow highlight spans.
        for (var k = 1; k <= 3; k++) {
          var t = k * 0.25;
          var sx = prev.x + (p.x - prev.x) * t;
          var sy = prev.y + (p.y - prev.y) * t;
          if (sx >= expanded.left && sx <= expanded.right &&
              sy >= expanded.top && sy <= expanded.bottom) {
            return true;
          }
        }
      }
    }
    return false;
  }

  function boundsOfPoints(points) {
    var left = Infinity, top = Infinity, right = -Infinity, bottom = -Infinity;
    for (var i = 0; i < points.length; i++) {
      var p = points[i];
      if (p.x < left) left = p.x;
      if (p.y < top) top = p.y;
      if (p.x > right) right = p.x;
      if (p.y > bottom) bottom = p.y;
    }
    return { left: left, top: top, right: right, bottom: bottom };
  }

  function createTextWalker(root) {
    return document.createTreeWalker(root || document.body, NodeFilter.SHOW_TEXT, {
      acceptNode: function(node) {
        if (!node.nodeValue || !node.nodeValue.length) return NodeFilter.FILTER_REJECT;
        if (isFurigana(node)) return NodeFilter.FILTER_REJECT;
        return NodeFilter.FILTER_ACCEPT;
      }
    });
  }

  function collectVisibleCharsInBounds(searchRect, pad) {
    var viewport = contentViewport();
    var walker = createTextWalker(document.body);
    var node;
    var range = document.createRange();
    var chars = [];
    while ((node = walker.nextNode())) {
      var parent = node.parentElement;
      if (!parent) continue;
      var parentRect = parent.getBoundingClientRect();
      if (parentRect.width <= 0 && parentRect.height <= 0) continue;
      if (!rectsIntersect(parentRect, viewport, 4)) continue;
      if (!rectsIntersect(parentRect, searchRect, pad)) continue;

      var text = node.textContent || '';
      for (var i = 0; i < text.length;) {
        var end = nextCodePointOffset(text, i);
        var ch = text.slice(i, end);
        if (!/^[\s\u200B\uFEFF]$/.test(ch)) {
          range.setStart(node, i);
          range.setEnd(node, end);
          var rects = range.getClientRects();
          var rect = rects.length ? rects[0] : range.getBoundingClientRect();
          if (rect && rect.width > 0 && rect.height > 0 &&
              rectsIntersect(rect, viewport, 2) &&
              rectsIntersect(rect, searchRect, pad)) {
            chars.push({
              node: node,
              start: i,
              end: end,
              ch: ch,
              rect: {
                left: rect.left,
                top: rect.top,
                right: rect.right,
                bottom: rect.bottom,
                cx: (rect.left + rect.right) * 0.5,
                cy: (rect.top + rect.bottom) * 0.5,
                width: rect.width,
                height: rect.height
              }
            });
          }
        }
        i = end;
      }
    }
    return chars;
  }

  // Finds the best non-furigana character near (x, y), allowing natural underlining
  // slightly below horizontal text or beside a vertical column.
  function findNearestChar(x, y, candidates, vertical) {
    var best = null;
    var bestScore = Infinity;
    var maxCross = 42;
    var maxInline = 28;
    for (var i = 0; i < candidates.length; i++) {
      var c = candidates[i];
      var r = c.rect;
      var inlineDist = vertical
        ? (y < r.top ? r.top - y : (y > r.bottom ? y - r.bottom : 0))
        : (x < r.left ? r.left - x : (x > r.right ? x - r.right : 0));
      var crossDist = vertical
        ? (x < r.left ? r.left - x : (x > r.right ? x - r.right : 0))
        : (y < r.top ? r.top - y : (y > r.bottom ? y - r.bottom : 0));
      if (crossDist > maxCross || inlineDist > maxInline) continue;
      // Weight cross-axis distance slightly higher so we stay on the intended line/column.
      var score = inlineDist * 1.0 + crossDist * 1.25;
      if (score < bestScore) {
        bestScore = score;
        best = c;
      }
    }
    return best;
  }

  function comparePositions(aNode, aOffset, bNode, bOffset) {
    var rA = document.createRange();
    rA.setStart(aNode, aOffset);
    rA.collapse(true);
    var rB = document.createRange();
    rB.setStart(bNode, bOffset);
    rB.collapse(true);
    return rA.compareBoundaryPoints(Range.START_TO_START, rB);
  }

  function extractBlockContextText(node, fallbackSentence) {
    var base = (fallbackSentence || '').trim();
    var el = node && node.nodeType === Node.TEXT_NODE ? node.parentElement : node;
    var block = el && el.closest ? el.closest('p, div, li, blockquote, section, article') : null;
    if (!block) return base;
    var walker = createTextWalker(block);
    var parts = [];
    var current;
    var totalLen = 0;
    while ((current = walker.nextNode())) {
      var chunk = current.textContent || '';
      if (!chunk) continue;
      parts.push(chunk);
      totalLen += chunk.length;
      if (totalLen > 600) break;
    }
    var blockText = parts.join('').replace(/\s+/g, ' ').trim();
    if (!blockText || blockText.length <= base.length) return base;
    if (blockText.length <= 320) return blockText;
    if (base) {
      var idx = blockText.indexOf(base);
      if (idx >= 0) {
        var half = Math.max(0, Math.floor((320 - base.length) / 2));
        var start = Math.max(0, idx - half);
        var end = Math.min(blockText.length, start + 320);
        return blockText.slice(start, end).trim();
      }
    }
    return base || blockText.slice(0, 320).trim();
  }

  function buildSelectionSegments(range, maxLength) {
    var segments = global.hoshiReaderDomText
      ? global.hoshiReaderDomText.selectedTextSegments(range)
      : [];
    var text = '';
    var trimmed = [];
    for (var i = 0; i < segments.length; i++) {
      var seg = segments[i];
      var content = seg.node.textContent || '';
      var offset = seg.start;
      var start = offset;
      while (offset < seg.end && text.length < maxLength) {
        var next = nextCodePointOffset(content, offset);
        text += content.slice(offset, next);
        offset = next;
      }
      if (offset > start) {
        trimmed.push({ node: seg.node, start: start, end: offset });
      }
      if (text.length >= maxLength) break;
    }
    return { text: text, ranges: trimmed };
  }

  global.hoshiStylus = {
    lastCircledRange: null,

    extractCircledSelection: function(points, maxLength) {
      if (!points || points.length < 3) return null;
      var bounds = boundsOfPoints(points);
      var candidates = collectVisibleCharsInBounds(bounds, 12);
      if (!candidates.length) return null;

      var enclosed = [];
      for (var i = 0; i < candidates.length; i++) {
        var c = candidates[i];
        var inside = pointInPolygon(c.rect.cx, c.rect.cy, points);
        if (!inside) {
          // Generous interior margin for small circles around single kanji.
          var margin = Math.min(c.rect.width, c.rect.height) * 0.35;
          var inBBox = c.rect.cx >= bounds.left - margin &&
            c.rect.cx <= bounds.right + margin &&
            c.rect.cy >= bounds.top - margin &&
            c.rect.cy <= bounds.bottom + margin;
          if (inBBox) {
            for (var s = 0; s < points.length; s++) {
              var a = points[s];
              var b = points[(s + 1) % points.length];
              if (distancePointToSegment(c.rect.cx, c.rect.cy, a.x, a.y, b.x, b.y) <= margin) {
                inside = true;
                break;
              }
            }
          }
        }
        if (inside) enclosed.push({ candidate: c, index: i });
      }

      // Partition enclosed chars into contiguous DOM-order clusters so grazing an
      // adjacent vertical column never bridges unrelated characters in between.
      var chosen = [];
      if (enclosed.length) {
        var clusters = [];
        var currentCluster = [enclosed[0]];
        for (var ci = 1; ci < enclosed.length; ci++) {
          if (enclosed[ci].index - enclosed[ci - 1].index <= 3) {
            currentCluster.push(enclosed[ci]);
          } else {
            clusters.push(currentCluster);
            currentCluster = [enclosed[ci]];
          }
        }
        clusters.push(currentCluster);
        var centerX = (bounds.left + bounds.right) * 0.5;
        var centerY = (bounds.top + bounds.bottom) * 0.5;
        var bestCluster = clusters[0];
        var bestClusterScore = -Infinity;
        for (var k = 0; k < clusters.length; k++) {
          var cl = clusters[k];
          var avgDist = 0;
          for (var m = 0; m < cl.length; m++) {
            var r = cl[m].candidate.rect;
            avgDist += Math.hypot(r.cx - centerX, r.cy - centerY);
          }
          avgDist /= cl.length;
          // Strongly prefer larger enclosed cluster; break ties by closeness to circle center.
          var score = cl.length * 100 - avgDist;
          if (score > bestClusterScore) {
            bestClusterScore = score;
            bestCluster = cl;
          }
        }
        chosen = bestCluster.map(function(item) { return item.candidate; });
      }

      // Fallback: if the circle closely wrapped a character but missed its exact center,
      // pick the character closest to the circle centroid.
      if (!chosen.length) {
        var cx = (bounds.left + bounds.right) * 0.5;
        var cy = (bounds.top + bounds.bottom) * 0.5;
        var nearest = null;
        var nearestDist = Infinity;
        for (var j = 0; j < candidates.length; j++) {
          var d = distanceToRect(cx, cy, candidates[j].rect);
          if (d < nearestDist && d <= 28) {
            nearestDist = d;
            nearest = candidates[j];
          }
        }
        if (nearest) chosen.push(nearest);
      }

      if (!chosen.length) return null;

      var first = chosen[0];
      var last = chosen[chosen.length - 1];
      var fullRange = document.createRange();
      fullRange.setStart(first.node, first.start);
      fullRange.setEnd(last.node, last.end);
      this.lastCircledRange = fullRange.cloneRange();

      var allSegments = global.hoshiReaderDomText
        ? global.hoshiReaderDomText.selectedTextSegments(fullRange)
        : [];
      var fullText = allSegments.map(function(seg) {
        return (seg.node.textContent || '').slice(seg.start, seg.end);
      }).join('').trim();
      if (!fullText) return null;

      var sel = global.hoshiSelection;
      var scanCap = Math.max(1, maxLength || 24);
      var lookupData = buildSelectionSegments(fullRange, scanCap);
      var sentenceContext = sel && sel.getSentenceContext
        ? sel.getSentenceContext(first.node, first.start)
        : { sentence: fullText, sentenceOffset: 0 };

      if (sel && lookupData.text && lookupData.ranges.length) {
        sel.clearSelection();
        sel.selection = {
          startNode: first.node,
          startOffset: first.start,
          ranges: lookupData.ranges,
          semanticRanges: lookupData.ranges,
          text: lookupData.text
        };
        var normalizedOffset = global.hoshiReader && sel.getNormalizedOffset
          ? sel.getNormalizedOffset(first.node, first.start)
          : null;
        var rect = sel.getSelectionRect(first.rect.cx, first.rect.cy) || {
          x: bounds.left,
          y: bounds.top,
          width: Math.max(1, bounds.right - bounds.left),
          height: Math.max(1, bounds.bottom - bounds.top)
        };
        sel.postTextSelected({
          text: lookupData.text,
          sentence: sentenceContext.sentence,
          rect: rect,
          chapterIndex: sel.chapterIndex ? sel.chapterIndex(first.node) : null,
          normalizedOffset: normalizedOffset,
          sentenceOffset: sentenceContext.sentenceOffset
        });
      }

      var surroundingContext = extractBlockContextText(first.node, sentenceContext.sentence || fullText);
      return {
        text: fullText,
        sentence: sentenceContext.sentence || fullText,
        context: surroundingContext || sentenceContext.sentence || fullText,
        count: fullText.length
      };
    },

    highlightStroke: function(points, color, id) {
      if (!points || points.length < 2 || !global.hoshiHighlights) return null;
      var vertical = isVertical();
      var bounds = boundsOfPoints(points);
      var candidates = collectVisibleCharsInBounds(bounds, 44);
      if (!candidates.length) return null;

      // Sample along the stroke from start forward and end backward so slight margin overshoot works.
      var startChar = null;
      var maxProbe = Math.min(points.length, 10);
      for (var i = 0; i < maxProbe; i++) {
        var idx = Math.floor((i * (points.length - 1)) / Math.max(1, maxProbe - 1));
        startChar = findNearestChar(points[idx].x, points[idx].y, candidates, vertical);
        if (startChar) break;
      }
      var endChar = null;
      for (var j = maxProbe - 1; j >= 0; j--) {
        var endIdx = Math.floor((j * (points.length - 1)) / Math.max(1, maxProbe - 1));
        endChar = findNearestChar(points[endIdx].x, points[endIdx].y, candidates, vertical);
        if (endChar) break;
      }
      if (!startChar || !endChar) return null;

      var first = startChar;
      var last = endChar;
      if (comparePositions(first.node, first.start, last.node, last.start) > 0) {
        first = endChar;
        last = startChar;
      }

      var range = document.createRange();
      range.setStart(first.node, first.start);
      range.setEnd(last.node, last.end);
      if (range.collapsed) return null;

      var selection = global.getSelection();
      if (selection) selection.removeAllRanges();
      global.hoshiHighlights.pendingRange = range;
      return global.hoshiHighlights.createHighlight(color, id);
    },

    highlightLastCircled: function(color, id) {
      if (!this.lastCircledRange || this.lastCircledRange.collapsed || !global.hoshiHighlights) {
        return null;
      }
      var selection = global.getSelection();
      if (selection) selection.removeAllRanges();
      global.hoshiHighlights.pendingRange = this.lastCircledRange.cloneRange();
      var result = global.hoshiHighlights.createHighlight(color, id);
      this.lastCircledRange = null;
      return result;
    },

    eraseHighlightAtStroke: function(points) {
      if (!points || !points.length || !global.hoshiHighlights || !global.hoshiHighlights.highlights) {
        return { removedIds: [] };
      }
      var toRemove = [];
      global.hoshiHighlights.highlights.forEach(function(entry, id) {
        if (!entry || !entry.wrappers || !entry.wrappers.length) return;
        for (var i = 0; i < entry.wrappers.length; i++) {
          var wrapper = entry.wrappers[i];
          var rects = wrapper.getClientRects();
          for (var r = 0; r < rects.length; r++) {
            var rect = rects[r];
            if (rect.width <= 0 && rect.height <= 0) continue;
            if (strokeIntersectsRect(points, rect, 12)) {
              toRemove.push(id);
              return;
            }
          }
        }
      });
      for (var k = 0; k < toRemove.length; k++) {
        global.hoshiHighlights.removeHighlight(toRemove[k]);
      }
      return { removedIds: toRemove };
    }
  };
})(window);
