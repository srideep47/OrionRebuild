/*
 * Minimal offline renderer for the Orion design files (*.dc.html).
 * It lets each screen open in a normal browser without the design canvas.
 * Supports: {{ path }} holes, <sc-for list as>, <sc-if value>, onClick handlers,
 * class Component extends DCLogic { renderVals() } with setState.
 * This is a viewing aid only. It is not part of the Orion app.
 */
(function () {
  class DCLogic {
    constructor(props) { this.props = props || {}; this.state = null; }
    setState(patch) { this.state = Object.assign({}, this.state, patch); render(); }
    forceUpdate() { render(); }
  }

  var root, template, logic;

  function lookup(expr, scope) {
    expr = expr.trim();
    if (expr === 'true') return true;
    if (expr === 'false') return false;
    if (expr === 'null') return null;
    if (/^-?\d+(\.\d+)?$/.test(expr)) return Number(expr);
    if (/^(['"]).*\1$/.test(expr)) return expr.slice(1, -1);
    var parts = expr.split('.');
    var v = scope;
    for (var i = 0; i < parts.length; i++) {
      if (v == null) return undefined;
      v = v[parts[i]];
    }
    return v;
  }

  var WHOLE = /^\s*\{\{([^}]+)\}\}\s*$/;
  var ANY = /\{\{([^}]+)\}\}/g;

  function interp(text, scope) {
    return text.replace(ANY, function (_, e) {
      var v = lookup(e, scope);
      return v == null ? '' : String(v);
    });
  }

  function walk(node, scope, out) {
    if (node.nodeType === 3) {
      out.appendChild(document.createTextNode(interp(node.nodeValue, scope)));
      return;
    }
    if (node.nodeType !== 1) return;
    var tag = node.tagName.toLowerCase();
    if (tag === 'sc-for') {
      var list = lookup((node.getAttribute('list') || '').replace(/[{}]/g, ''), scope) || [];
      var as = node.getAttribute('as') || 'item';
      list.forEach(function (item, idx) {
        var s = Object.create(scope);
        s[as] = item;
        s.$index = idx;
        node.childNodes.forEach(function (c) { walk(c, s, out); });
      });
      return;
    }
    if (tag === 'sc-if') {
      var cond = lookup((node.getAttribute('value') || '').replace(/[{}]/g, ''), scope);
      if (cond) node.childNodes.forEach(function (c) { walk(c, scope, out); });
      return;
    }
    var el = node.cloneNode(false);
    Array.prototype.slice.call(node.attributes).forEach(function (a) {
      var m = a.value.match(WHOLE);
      if (/^on/i.test(a.name)) {
        el.removeAttribute(a.name);
        var fn = m ? lookup(m[1], scope) : null;
        if (typeof fn === 'function') el.addEventListener(a.name.slice(2).toLowerCase(), function (e) { e.preventDefault(); fn(e); });
        return;
      }
      if (a.name.indexOf('hint-') === 0) { el.removeAttribute(a.name); return; }
      if (m) {
        var v = lookup(m[1], scope);
        if (v === false || v == null) el.removeAttribute(a.name);
        else el.setAttribute(a.name, String(v));
      } else if (a.value.indexOf('{{') >= 0) {
        el.setAttribute(a.name, interp(a.value, scope));
      }
    });
    var kids = node.content ? node.content.childNodes : node.childNodes;
    kids.forEach(function (c) { walk(c, scope, el); });
    out.appendChild(el);
  }

  function render() {
    var vals = logic.renderVals ? logic.renderVals() : {};
    var frag = document.createDocumentFragment();
    template.content.childNodes.forEach(function (c) { walk(c, vals, frag); });
    root.innerHTML = '';
    root.appendChild(frag);
  }

  function boot() {
    var xdc = document.querySelector('x-dc');
    if (!xdc) return;
    var helmet = xdc.querySelector('helmet');
    if (helmet) {
      Array.prototype.slice.call(helmet.children).forEach(function (c) { document.head.appendChild(c); });
      helmet.remove();
    }
    template = document.createElement('template');
    template.innerHTML = xdc.innerHTML;
    root = document.createElement('div');
    xdc.replaceWith(root);
    var script = document.querySelector('script[data-dc-script]');
    var Component = DCLogic;
    if (script) {
      try { Component = new Function('DCLogic', script.textContent + '\nreturn Component;')(DCLogic); }
      catch (e) { console.error('Design script failed', e); }
    }
    logic = new Component({});
    render();
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot);
  else boot();
})();
