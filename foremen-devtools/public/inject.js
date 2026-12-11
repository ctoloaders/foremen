/* Injected into every proxied page. Does nothing unless the page runs inside the DevTools shell.
   Provides: location reporting, annotate mode (element / area pick + comment popup),
   numbered markers for existing annotations and a review highlight. */
;(() => {
  if (window.parent === window || window.__dtInjected) return
  window.__dtInjected = true
  const post = (msg) => window.parent.postMessage({ dt: true, ...msg }, '*')

  // ---- location reporting -----------------------------------------------------------------
  const reportLocation = () => post({ type: 'location', href: location.pathname + location.search + location.hash, title: document.title })
  for (const fn of ['pushState', 'replaceState']) {
    const orig = history[fn]
    history[fn] = function (...a) {
      const r = orig.apply(this, a)
      setTimeout(reportLocation, 0)
      return r
    }
  }
  addEventListener('popstate', reportLocation)
  addEventListener('hashchange', reportLocation)
  addEventListener('load', reportLocation)
  setInterval(reportLocation, 1500)
  reportLocation()

  // ---- element description ----------------------------------------------------------------
  const cssEsc = (s) => (window.CSS && CSS.escape ? CSS.escape(s) : String(s).replace(/[^\w-]/g, '\\$&'))
  const visibleText = (el) => (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim()
  const isHashy = (c) => /\d{3,}|^[a-z]{1,2}-[\w-]{6,}$|^css-|^_/.test(c)

  function selectorFor(el) {
    const testId = el.getAttribute('data-testid')
    if (testId) return `[data-testid="${testId}"]`
    if (el.id && !/\d{4,}|:r/.test(el.id)) return `#${cssEsc(el.id)}`
    const parts = []
    let node = el
    while (node && node.nodeType === 1 && node !== document.documentElement && parts.length < 5) {
      const tid = node.getAttribute('data-testid')
      if (tid) {
        parts.unshift(`[data-testid="${tid}"]`)
        break
      }
      let part = node.tagName.toLowerCase()
      const aria = node.getAttribute('aria-label')
      const role = node.getAttribute('role')
      if (aria) part += `[aria-label="${aria.slice(0, 40)}"]`
      else if (role) part += `[role="${role}"]`
      else {
        const cls = [...node.classList].filter((c) => !isHashy(c)).slice(0, 2)
        if (cls.length) part += '.' + cls.map(cssEsc).join('.')
      }
      const parent = node.parentElement
      if (parent) {
        const same = [...parent.children].filter((c) => c.tagName === node.tagName)
        if (same.length > 1) part += `:nth-of-type(${same.indexOf(node) + 1})`
      }
      parts.unshift(part)
      node = node.parentElement
    }
    return parts.join(' > ')
  }

  function reactChain(el) {
    const key = Object.keys(el).find((k) => k.startsWith('__reactFiber$'))
    if (!key) return []
    const names = []
    let f = el[key]
    while (f && names.length < 4) {
      const t = f.type
      const name = t && typeof t !== 'string' ? t.displayName || t.name || t.render?.name : null
      if (name && name.length > 3 && /^[A-Z]/.test(name) && !/^(Fragment|Suspense|Provider|Consumer|Context)/.test(name)) names.push(name)
      f = f.return
    }
    return names
  }

  function describe(el) {
    const text = visibleText(el).slice(0, 80)
    const label = el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.getAttribute('name') || ''
    return {
      kind: 'element',
      selector: selectorFor(el),
      tag: el.tagName.toLowerCase(),
      text,
      label,
      component: reactChain(el),
    }
  }

  function identifier(d) {
    if (d.kind === 'area') {
      const short = (s) => s.split(' > ').slice(-2).join(' > ')
      const inside = d.contains.map((c) => `${short(c.selector)}${c.text ? ` "${c.text.slice(0, 30)}"` : ''}`).join('; ')
      return `area ${d.rect.w}x${d.rect.h}@(${d.rect.x},${d.rect.y}) in ${short(d.container)}${inside ? ` containing ${inside}` : ''}`
    }
    let s = d.selector
    if (d.text) s += ` "${d.text.slice(0, 50)}"`
    else if (d.label) s += ` [${d.label}]`
    if (d.component?.length) s += ` (React: ${d.component.join(' < ')})`
    return s
  }

  function commonAncestor(els) {
    let node = els[0]
    while (node && !els.every((e) => node.contains(e))) node = node.parentElement
    return node || document.body
  }

  // ---- annotate mode ----------------------------------------------------------------------
  let host = null
  let root = null
  let layers = null
  let mode = false
  let drag = null
  let popupOpen = false
  let lastHover = null
  let viewport = { name: 'desktop', label: 'Desktop', w: innerWidth, h: innerHeight }
  let netSelected = 0
  let repick = false

  function ensureUi() {
    if (host) return
    host = document.createElement('div')
    host.id = '__dt-host'
    host.style.cssText = 'all:initial;position:fixed;inset:0;z-index:2147483647;pointer-events:none'
    root = host.attachShadow({ mode: 'open' })
    root.innerHTML = `
      <style>
        .box{position:fixed;border:2px solid #6366f1;background:rgba(99,102,241,.12);border-radius:3px;pointer-events:none;display:none}
        .tag{position:absolute;top:-22px;left:-2px;background:#6366f1;color:#fff;font:600 11px system-ui;padding:2px 6px;border-radius:3px;white-space:nowrap;max-width:420px;overflow:hidden;text-overflow:ellipsis}
        .sel{border-style:dashed;background:rgba(99,102,241,.18)}
        .marker{position:fixed;border:2px solid #f59e0b;border-radius:3px;pointer-events:none;background:rgba(245,158,11,.07)}
        .marker.done{border-color:#10b981;background:rgba(16,185,129,.07)}
        .marker.sent{border-color:#3b82f6;background:rgba(59,130,246,.07)}
        .marker b{position:absolute;top:-10px;left:-10px;width:20px;height:20px;border-radius:50%;background:#f59e0b;color:#fff;font:700 11px/20px system-ui;text-align:center}
        .marker.done b{background:#10b981}.marker.sent b{background:#3b82f6}
        .pulse{position:fixed;border:3px solid #ec4899;border-radius:4px;pointer-events:none;box-shadow:0 0 0 4px rgba(236,72,153,.25);animation:p 1.1s ease-in-out infinite}
        @keyframes p{50%{box-shadow:0 0 0 10px rgba(236,72,153,.05)}}
        .popup{position:fixed;width:300px;background:#fff;color:#111;border:1px solid #c7c7d1;border-radius:8px;box-shadow:0 8px 28px rgba(0,0,0,.25);font:13px system-ui;pointer-events:auto;display:none}
        .popup .hd{padding:8px 10px;border-bottom:1px solid #eee;font-size:11px;color:#555;max-height:44px;overflow:hidden;word-break:break-all}
        .popup textarea{display:block;width:calc(100% - 20px);margin:8px 10px;height:70px;resize:vertical;border:1px solid #c7c7d1;border-radius:6px;padding:6px;font:13px system-ui;box-sizing:border-box}
        .popup .ft{display:flex;justify-content:flex-end;gap:6px;padding:0 10px 10px}
        .popup button{font:600 12px system-ui;padding:5px 12px;border-radius:6px;border:1px solid #c7c7d1;background:#f4f4f7;cursor:pointer}
        .popup button.pri{background:#6366f1;border-color:#6366f1;color:#fff}
        .popup .opt{display:flex;align-items:center;gap:6px;padding:0 10px 6px;font-size:12px;color:#333;cursor:pointer}
        .popup .vp{padding:6px 10px 0;font-size:11px;color:#6366f1;font-weight:600}
        .hint{position:fixed;top:8px;left:50%;transform:translateX(-50%);background:#111;color:#fff;font:12px system-ui;padding:6px 12px;border-radius:999px;display:none;pointer-events:none}
      </style>
      <div class="box" id="hover"><span class="tag"></span></div>
      <div class="box sel" id="sel"></div>
      <div id="markers"></div><div id="pulse"></div>
      <div class="hint" id="hint">Click an element or drag an area · Esc to stop</div>
      <div class="popup" id="popup">
        <div class="hd" id="phd"></div>
        <div class="vp" id="pvp"></div>
        <textarea id="pta" placeholder="What should be done here?"></textarea>
        <label class="opt"><input type="checkbox" id="pall" /> Applies to all screen sizes</label>
        <label class="opt" id="pnetrow" style="display:none"><input type="checkbox" id="pnet" /> <span id="pnettxt"></span></label>
        <div class="ft"><button id="pcancel">Cancel</button><button class="pri" id="padd">Add comment</button></div>
      </div>`
    layers = {
      hover: root.getElementById('hover'),
      sel: root.getElementById('sel'),
      markers: root.getElementById('markers'),
      pulse: root.getElementById('pulse'),
      hint: root.getElementById('hint'),
      popup: root.getElementById('popup'),
      phd: root.getElementById('phd'),
      pta: root.getElementById('pta'),
      pvp: root.getElementById('pvp'),
      pall: root.getElementById('pall'),
      pnet: root.getElementById('pnet'),
      pnetrow: root.getElementById('pnetrow'),
      pnettxt: root.getElementById('pnettxt'),
    }
    root.getElementById('pcancel').onclick = closePopup
    root.getElementById('padd').onclick = submitPopup
    layers.pta.addEventListener('keydown', (e) => {
      e.stopPropagation()
      if (e.key === 'Enter' && (e.metaKey || e.ctrlKey)) submitPopup()
      if (e.key === 'Escape') closePopup()
    })
    // Everything that happens inside our UI stays inside it: the page (Radix popovers, dialogs, focus traps)
    // listens on document and would treat a click in our popup as an outside click.
    for (const type of ['pointerdown', 'pointerup', 'mousedown', 'mouseup', 'click', 'dblclick', 'contextmenu', 'touchstart', 'touchend', 'focusin', 'focusout', 'keydown', 'keyup', 'keypress', 'input', 'wheel']) {
      host.addEventListener(type, (e) => e.stopPropagation())
    }
    document.documentElement.appendChild(host)
  }

  const place = (box, r) => {
    box.style.display = 'block'
    box.style.left = r.left + 'px'
    box.style.top = r.top + 'px'
    box.style.width = r.width + 'px'
    box.style.height = r.height + 'px'
  }

  const inUi = (e) => e.composedPath().includes(host)

  function elementAt(x, y) {
    host.style.display = 'none'
    const el = document.elementFromPoint(x, y)
    host.style.display = ''
    // Icons: pick the button/link that owns the svg, not a <path> inside it.
    if (el && el.closest && el.closest('svg')) {
      return el.closest('button, a, [role="button"], [data-testid]') || el.closest('svg')
    }
    return el
  }

  let cursorStyle = null
  function setMode(on) {
    mode = on
    ensureUi()
    if (on) {
      cursorStyle = document.createElement('style')
      cursorStyle.textContent = '*{cursor:crosshair !important}'
      document.head.appendChild(cursorStyle)
      layers.hint.style.display = 'block'
      layers.hint.textContent = repick ? 'Pick the new element or area · Esc to cancel' : 'Click an element or drag an area · Esc to stop'
    } else {
      cursorStyle?.remove()
      layers.hint.style.display = 'none'
      layers.hover.style.display = 'none'
      layers.sel.style.display = 'none'
      closePopup()
    }
  }

  let pending = null
  function openPopup(descriptor, anchor) {
    pending = descriptor
    popupOpen = true
    layers.phd.textContent = identifier(descriptor)
    layers.pta.value = ''
    layers.pall.checked = false
    layers.pvp.textContent = `${viewport.label} ${viewport.w}×${viewport.h}`
    layers.pnetrow.style.display = netSelected > 0 ? 'flex' : 'none'
    layers.pnet.checked = netSelected > 0
    layers.pall.parentElement.style.display = repick ? 'none' : 'flex'
    if (repick) layers.pnetrow.style.display = 'none'
    layers.pta.placeholder = repick ? 'Optional: update the comment' : 'What should be done here?'
    root.getElementById('padd').textContent = repick ? 'Use this element' : 'Add comment'
    layers.pnettxt.textContent = `Attach ${netSelected} selected API call(s)`
    const p = layers.popup
    p.style.display = 'block'
    const w = 300
    const left = Math.min(Math.max(8, anchor.x), innerWidth - w - 8)
    const top = Math.min(anchor.y + 12, innerHeight - 190)
    p.style.left = left + 'px'
    p.style.top = Math.max(8, top) + 'px'
    layers.pta.focus()
  }

  function closePopup() {
    popupOpen = false
    pending = null
    if (layers) {
      layers.popup.style.display = 'none'
      layers.sel.style.display = 'none'
    }
  }

  function submitPopup() {
    const comment = layers.pta.value.trim()
    if ((!comment && !repick) || !pending) return
    post({
      type: 'annotation',
      annotation: {
        url: location.pathname + location.search + location.hash,
        target: pending,
        identifier: identifier(pending),
        comment,
        viewport: { name: viewport.name, label: viewport.label, w: viewport.w, h: viewport.h },
        allSizes: layers.pall.checked,
        repick,
        attachCalls: netSelected > 0 && layers.pnet.checked,
      },
    })
    closePopup()
  }

  document.addEventListener(
    'mousemove',
    (e) => {
      if (!mode || popupOpen || inUi(e)) return
      if (drag) {
        const dx = e.clientX - drag.x
        const dy = e.clientY - drag.y
        if (!drag.area && Math.hypot(dx, dy) > 6) drag.area = true
        if (drag.area) {
          place(layers.sel, {
            left: Math.min(drag.x, e.clientX),
            top: Math.min(drag.y, e.clientY),
            width: Math.abs(dx),
            height: Math.abs(dy),
          })
          layers.hover.style.display = 'none'
        }
        return
      }
      const el = elementAt(e.clientX, e.clientY)
      if (!el || el === document.documentElement) return
      lastHover = el
      place(layers.hover, el.getBoundingClientRect())
      layers.hover.querySelector('.tag').textContent = selectorFor(el).split(' > ').slice(-1)[0]
    },
    true,
  )

  document.addEventListener(
    'mousedown',
    (e) => {
      if (inUi(e)) return
      if (popupOpen) {
        e.preventDefault()
        e.stopPropagation()
        return
      }
      if (!mode) return
      e.preventDefault()
      e.stopPropagation()
      drag = { x: e.clientX, y: e.clientY, area: false }
    },
    true,
  )

  document.addEventListener(
    'mouseup',
    (e) => {
      if (inUi(e)) return
      if (popupOpen) {
        e.preventDefault()
        e.stopPropagation()
        drag = null
        return
      }
      if (!mode || !drag) return
      e.preventDefault()
      e.stopPropagation()
      const d = drag
      drag = null
      if (popupOpen) return
      if (d.area) {
        const rect = {
          left: Math.min(d.x, e.clientX),
          top: Math.min(d.y, e.clientY),
          width: Math.abs(e.clientX - d.x),
          height: Math.abs(e.clientY - d.y),
        }
        const inside = [...document.body.querySelectorAll('*')].filter((el) => {
          if (el.closest('#__dt-host')) return false
          const r = el.getBoundingClientRect()
          return r.width > 0 && r.height > 0 && r.left >= rect.left - 2 && r.top >= rect.top - 2 && r.right <= rect.left + rect.width + 2 && r.bottom <= rect.top + rect.height + 2
        })
        // Keep the outermost fully-contained elements (a readable subset of the area).
        const top = inside.filter((el) => !inside.some((o) => o !== el && o.contains(el))).slice(0, 6)
        const container = top.length ? commonAncestor(top) : elementAt(rect.left + rect.width / 2, rect.top + rect.height / 2) || document.body
        const descriptor = {
          kind: 'area',
          rect: { x: Math.round(rect.left + scrollX), y: Math.round(rect.top + scrollY), w: Math.round(rect.width), h: Math.round(rect.height) },
          container: selectorFor(container),
          component: reactChain(container),
          contains: top.map((el) => ({ selector: selectorFor(el), text: visibleText(el).slice(0, 40) })),
        }
        openPopup(descriptor, { x: rect.left, y: rect.top + rect.height })
      } else {
        const el = elementAt(e.clientX, e.clientY) || lastHover
        if (!el || el === document.documentElement) return
        place(layers.sel, el.getBoundingClientRect())
        openPopup(describe(el), { x: e.clientX, y: e.clientY })
      }
    },
    true,
  )

  for (const type of ['click', 'dblclick', 'auxclick', 'contextmenu', 'focusin']) {
    document.addEventListener(
      type,
      (e) => {
        if ((!mode && !popupOpen) || inUi(e)) return
        e.preventDefault()
        e.stopPropagation()
      },
      true,
    )
  }
  // Pointer events must NOT be default-prevented: that suppresses the compatibility mouse events
  // (mousedown/mouseup) our picker relies on. Stop propagation only, so the app does not react.
  for (const type of ['pointerdown', 'pointerup', 'touchstart', 'touchend']) {
    document.addEventListener(
      type,
      (e) => {
        if ((!mode && !popupOpen) || inUi(e)) return
        e.stopPropagation()
      },
      true,
    )
  }

  document.addEventListener(
    'keydown',
    (e) => {
      if (!popupOpen || inUi(e) || (e.altKey && e.code === 'KeyA')) return
      if (e.key === 'Escape') closePopup()
      e.preventDefault()
      e.stopPropagation()
    },
    true,
  )

  // Hotkey (Alt+A) toggles annotate mode; handled by the shell.
  document.addEventListener(
    'keydown',
    (e) => {
      if (e.altKey && e.code === 'KeyA' && !e.metaKey && !e.ctrlKey) {
        e.preventDefault()
        post({ type: 'hotkey' })
      }
    },
    true,
  )

  document.addEventListener(
    'keydown',
    (e) => {
      if (mode && e.key === 'Escape' && !popupOpen) {
        setMode(false)
        post({ type: 'mode', on: false })
      }
    },
    true,
  )

  // ---- markers and review highlight -------------------------------------------------------
  function resolve(t) {
    if (!t) return null
    try {
      if (t.kind === 'area') {
        const c = t.container && document.querySelector(t.container)
        if (c) return { rect: c.getBoundingClientRect(), areaFallback: false, el: c }
        return { rect: { left: t.rect.x - scrollX, top: t.rect.y - scrollY, width: t.rect.w, height: t.rect.h } }
      }
      let el = t.selector && document.querySelector(t.selector)
      if (!el && t.text) {
        el = [...document.querySelectorAll(t.tag || '*')].find((n) => visibleText(n).startsWith(t.text.slice(0, 30)))
      }
      return el ? { rect: el.getBoundingClientRect(), el } : null
    } catch {
      return null
    }
  }

  let markerItems = []
  let pulseItem = null
  function drawMarkers() {
    if (!layers) return
    layers.markers.innerHTML = ''
    for (const it of markerItems) {
      const r = resolve(it.target)
      if (!r || (r.rect.width === 0 && r.rect.height === 0)) continue
      const div = document.createElement('div')
      div.className = `marker ${it.status || ''}`
      div.style.cssText = `left:${r.rect.left}px;top:${r.rect.top}px;width:${r.rect.width}px;height:${r.rect.height}px`
      div.innerHTML = `<b>${it.n}</b>`
      layers.markers.appendChild(div)
    }
    layers.pulse.innerHTML = ''
    if (pulseItem) {
      const r = resolve(pulseItem.target)
      if (r) {
        const div = document.createElement('div')
        div.className = 'pulse'
        div.style.cssText = `left:${r.rect.left - 3}px;top:${r.rect.top - 3}px;width:${r.rect.width + 6}px;height:${r.rect.height + 6}px`
        layers.pulse.appendChild(div)
      }
    }
  }
  let raf = 0
  const schedule = () => {
    if (raf) return
    raf = requestAnimationFrame(() => {
      raf = 0
      drawMarkers()
    })
  }
  addEventListener('scroll', schedule, true)
  addEventListener('resize', schedule)
  setInterval(() => (markerItems.length || pulseItem) && schedule(), 600)

  // ---- messages from the shell ------------------------------------------------------------
  addEventListener('message', (e) => {
    const m = e.data
    if (!m || !m.dt) return
    ensureUi()
    if (m.type === 'annotate') {
      repick = !!m.repick
      setMode(!!m.on)
    }
    if (m.type === 'viewport') viewport = m.viewport
    if (m.type === 'net-info') netSelected = m.selected || 0
    if (m.type === 'markers') {
      markerItems = m.items || []
      schedule()
    }
    if (m.type === 'highlight') {
      pulseItem = m.item || null
      if (pulseItem) {
        const r = resolve(pulseItem.target)
        r?.el?.scrollIntoView({ block: 'center', behavior: 'smooth' })
        if (!r) post({ type: 'highlight-miss', id: pulseItem.id })
      }
      schedule()
    }
  })
  post({ type: 'ready' })
})()
