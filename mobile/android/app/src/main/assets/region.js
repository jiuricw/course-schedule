/* One explicit crop. Only read visible pixels from one same-origin canvas or image.
   Leave cross-origin protections intact. No page text or input values are included. */
(function (x1, y1, x2, y2, viewWidth, viewHeight, expected) {
  'use strict';
  if (window !== top || location.href !== expected) return 'blocked';
  const auth = 'input[type=password],input[autocomplete="one-time-code"],input[name*="captcha" i]';
  const vp = window.visualViewport;
  const scale = (vp ? vp.width : innerWidth) / viewWidth;
  let left = (vp ? vp.offsetLeft : 0) + x1 * scale;
  let topY = (vp ? vp.offsetTop : 0) + y1 * scale;
  let width = (x2 - x1) * scale, height = (y2 - y1) * scale;
  if (x1 < 0 || y1 < 0 || x2 > viewWidth || y2 > viewHeight || !(width > 0 && height > 0)) return 'blocked';
  let doc = document, node;
  const unobstructed = (x,y,w,h) => {
    for (const fx of [0.1,0.5,0.9]) {
      for (const fy of [0.1,0.5,0.9]) {
        if (doc.elementFromPoint(x + w*fx,y + h*fy) !== node) return false;
      }
    }
    return true;
  };
  // Intersect the explicit crop with each frame's viewport before translating it.
  for (let depth = 0; depth <= 5; depth++) {
    if (doc.readyState !== 'complete' || doc.querySelector(auth)) return 'blocked';
    node = doc.elementFromPoint(left + width / 2, topY + height / 2);
    if (!node || !/^(IFRAME|FRAME)$/.test(node.tagName)) break;
    const child = node.contentDocument;
    if (!child || (child.location.origin !== location.origin &&
        !['about:blank','about:srcdoc'].includes(child.location.href))) return 'blocked';
    const rect = node.getBoundingClientRect();
    if (Math.abs(rect.width - node.offsetWidth) > 1 || Math.abs(rect.height - node.offsetHeight) > 1) return null;
    const x = rect.left + node.clientLeft, y = rect.top + node.clientTop;
    const right = Math.min(x + node.clientWidth, left + width);
    const bottom = Math.min(y + node.clientHeight, topY + height);
    left = Math.max(x,left);
    topY = Math.max(y,topY);
    width = right - left;
    height = bottom - topY;
    if (!(width > 0 && height > 0) || !unobstructed(left,topY,width,height)) return null;
    for (let n = node; n; n = n.parentElement) {
      const s = doc.defaultView.getComputedStyle(n);
      if (s.transform !== 'none' || parseFloat(s.opacity) < 0.95 || s.visibility !== 'visible') return null;
    }
    doc = child;
    left -= x;
    topY -= y;
  }
  if (!node || !/^(CANVAS|IMG)$/.test(node.tagName)) return null;
  const style = doc.defaultView.getComputedStyle(node);
  if (style.visibility !== 'visible' || style.transform !== 'none' || style.objectFit !== 'fill'
      || parseFloat(style.opacity) < 0.95) return null;
  const bounds = node.getBoundingClientRect();
  const pixelWidth = node.naturalWidth || node.width;
  const pixelHeight = node.naturalHeight || node.height;
  const sx = pixelWidth / bounds.width, sy = pixelHeight / bounds.height;
  const dx = Math.ceil(Math.max(0, (left - bounds.left) * sx));
  const dy = Math.ceil(Math.max(0, (topY - bounds.top) * sy));
  const dw = Math.floor(Math.min(pixelWidth, (left + width - bounds.left) * sx)) - dx;
  const dh = Math.floor(Math.min(pixelHeight, (topY + height - bounds.top) * sy)) - dy;
  if (!(dw > 32 && dh > 32)) return null;
  // Refuse hidden/overlaid elements rather than returning content the user cannot see.
  if (!unobstructed(bounds.left + dx/sx,bounds.top + dy/sy,dw/sx,dh/sy)) return null;
  try {
    const canvas = doc.createElement('canvas');
    const ratio = Math.min(1, 2700 / Math.max(dw, dh), Math.sqrt(4000000 / (dw * dh)));
    canvas.width = Math.floor(dw * ratio);
    canvas.height = Math.floor(dh * ratio);
    const ctx = canvas.getContext('2d');
    ctx.fillStyle = 'white';
    ctx.fillRect(0,0,canvas.width,canvas.height);
    ctx.drawImage(node,dx,dy,dw,dh,0,0,canvas.width,canvas.height);
    const data = canvas.toDataURL('image/png');
    return data.length < 1900000 ? data : canvas.toDataURL('image/jpeg',0.91);
  } catch (error) { return 'blocked'; }
})
