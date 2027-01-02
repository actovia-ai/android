'use strict'

// The shared compiler parses model text. Only data, never HTML or executable
// expressions, crosses from the compiled document into the view.
function add(parent, tag, text, style) {
  const node = document.createElement(tag)
  if (text != null) node.textContent = text
  if (style) node.className = style
  parent.appendChild(node)
  return node
}

function quiz(parent, { props, children }) {
  const form = add(parent, 'form')
  add(form, 'strong', props.title)
  const outcomes = children.map(({ props: question, children: options }, i) => {
    add(form, 'div', question.text)
    const picks = options.map(({ props: option }) => {
      const label = add(form, 'label')
      const input = add(label, 'input')
      input.type = 'radio'
      input.name = 'q' + i
      input.required = true
      add(label, 'span', option.text)
      return { input, correct: option.correct === 'true' }
    })
    const feedback = add(form, 'small')
    return reset => {
      const right = picks.some(pick => pick.correct && pick.input.checked)
      for (const pick of picks) pick.input.disabled = !reset
      feedback.textContent = reset ? '' : (right ? props.correct : props.incorrect) + '  ' + (question.explanation || '')
      return right ? 1 : 0
    }
  })
  const score = add(form, 'output')
  const button = add(form, 'button', props.submit)
  let checked = false
  form.onsubmit = event => {
    event.preventDefault()
    const sum = outcomes.reduce((n, check) => n + check(checked), 0)
    score.textContent = checked ? '' : props.score + '  ' + sum + ' / ' + outcomes.length
    if (checked) form.reset()
    button.textContent = checked ? props.submit : props.retry
    checked = !checked
  }
}

function svgNode(parent, tag, attrs) {
  const el = document.createElementNS('http://www.w3.org/2000/svg', tag)
  for (const [key, value] of Object.entries(attrs)) el.setAttribute(key, value)
  parent.appendChild(el)
  return el
}

function diagram(parent, props, children) {
  add(parent, 'small', props.label)
  const svg = svgNode(parent, 'svg', {viewBox: [0, 0, props.width, props.height].join(' ')})
  for (const { type, props: p } of children) {
    const stroke = p.tone === 'accent' ? 'var(--accent)' : 'var(--muted)'
    if (type === 'Path') svgNode(svg, 'path', { d: p.d, fill: 'none', stroke })
    else if (type === 'Line') svgNode(svg, 'line', { x1: p.x1, y1: p.y1, x2: p.x2, y2: p.y2, stroke })
    else if (type === 'Label') {
      svgNode(svg, 'text', {
        x: p.x, y: p.y, fill: 'currentColor', class: p.tone || 'neutral',
        'font-size': 12, 'text-anchor': 'middle'
      }).textContent = p.text
    }
    else if (type === 'Circle') svgNode(svg, 'circle', { cx: p.cx, cy: p.cy, r: p.radius, fill: stroke })
    else if (type === 'Rect') {
      const { x, y, width, height } = p
      svgNode(svg, 'rect', { x, y, width, height, rx: 8, stroke, fill: 'var(--fill)' })
      const center = {x: x + width / 2, 'text-anchor': 'middle', fill: 'currentColor'}
      svgNode(svg, 'text', {...center, y: y + height / 2 + (p.detail ? -3 : 4), 'font-size': 13}).textContent = p.text || ''
      if (p.detail) svgNode(svg, 'text', {...center, y: y + height / 2 + 13, 'font-size': 10}).textContent = p.detail
    } else throw Error('Unsupported shape')
  }
}

function glyph(parent, props, icons) {
  const size = props.size === 'large' ? 28 : props.size === 'small' ? 16 : 21
  const icon = svgNode(parent, 'svg', {
    viewBox: '0 0 24 24', fill: 'none', class: 'glyph ' + (props.tone || ''),
    width: size, height: size, 'aria-hidden': props.label ? 'false' : 'true'
  })
  icon.style.width = size + 'px'
  if (props.label) {
    icon.setAttribute('role', 'img')
    icon.setAttribute('aria-label', props.label)
  }
  const shapes = Object.prototype.hasOwnProperty.call(icons, props.name) ? icons[props.name] : null
  if (!shapes) return svgNode(icon, 'circle', {cx:12, cy:12, r:10, stroke:'currentColor'})
  for (const [tag, attrs] of shapes) {
    if (!['path','rect','circle','ellipse','line','polygon','polyline'].includes(tag)) continue
    const converted = {}
    for (const [key, value] of Object.entries(attrs)) {
      if (key !== 'key') converted[key.replace(/[A-Z]/g, c => '-' + c.toLowerCase())] = value
    }
    svgNode(icon, tag, converted)
  }
}

// Keep prose in the compiled UI and the chat in sync. Only local, numbered links
// are created here. The phone owns all navigation and image loading.
function decorateSources(root, sources) {
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT)
  const nodes = []
  while (walker.nextNode()) {
    const node = walker.currentNode
    if (node.data.includes('【') && !node.parentElement.closest('svg,button,option,summary,label,a')) nodes.push(node)
  }
  for (const node of nodes) {
    const fragment = document.createDocumentFragment()
    let offset = 0
    for (const match of node.data.matchAll(/【[\d,\s]+-source】(?:[ \t]*【[\d,\s]+-source】)*/g)) {
      fragment.append(node.data.slice(offset, match.index))
      offset = match.index + match[0].length
      const group = new Map()
      for (const rank of match[0].match(/\d+/g) || []) {
        const item = sources[Number(rank)]
        if (item) group.set(item.number, item.label)
      }
      if (!group.size) continue
      const [number, label] = group.entries().next().value
      const link = add(fragment, 'a', null, 'citation')
      link.href = '/source/' + number
      link.dataset.source = number
      add(link, 'i').setAttribute('aria-hidden', 'true')
      add(link, 'span', label)
      if (group.size > 1) add(link, 'small', '+' + (group.size - 1))
    }
    if (offset) {
      fragment.append(node.data.slice(offset))
      node.replaceWith(fragment)
    }
  }
}

window.cardSources = () => Array.from(new Set(Array.from(
  document.querySelectorAll('.citation'), link => Number(link.dataset.source))))
window.setCardIcon = (number, data) => {
  for (const icon of document.querySelectorAll('.citation[data-source="' + number + '"] i')) {
    icon.style.backgroundImage = 'url(data:image/png;base64,' + data + ')'
    icon.classList.add('loaded')
  }
}

function renderUI(source, theme, icons = {}, sources = {}) {
  document.documentElement.className = theme
  const compiled = compileActoviaUI(source, true)
  if (!compiled) {
    // Signal the native host without exposing a JavaScript bridge.
    document.title = 'error=interactive-ui'
    return
  }
  const defaults = Object.entries(JSON.parse(compiled).defaults)
  const state = new Map(defaults)
  const updates = []
  const refresh = () => updates.forEach(f => f())
  const number = expr => evaluateExpression(expr, state)
  const format = (value, opts) => Number.isFinite(value) ? value.toLocaleString(undefined, opts) : '—'

  function draw(parent, node) {
    const { type, props: p, children } = node
    if (p.showIf) {
      const parentBox = add(parent, 'section')
      updates.push(() => { parentBox.style.display = number(p.showIf) ? '' : 'none' })
      parent = parentBox
    }
    if (type === 'Icon') return glyph(parent, p, icons)
    if (type === 'Quiz') return quiz(parent, node)
    if (type === 'Diagram') return diagram(parent, p, children)
    if (type === 'Divider') return add(parent, 'hr')
    if (type === 'Heading') return add(parent, 'strong', p.text)
    if (type === 'Text' || type === 'Status') {
      const line = add(parent, 'div')
      for (const token of (p.text || p.label || '').split(/(\*\*.+?\*\*)/g)) {
        if (token.startsWith('**') && token.endsWith('**')) add(line, 'b', token.slice(2, -2))
        else line.append(document.createTextNode(token))
      }
      return
    }
    if (type === 'Button') {
      const button = add(parent, 'button', p.text)
      button.onclick = () => {
        for (const [key, value] of defaults) state.set(key, value)
        refresh()
      }
      return
    }
    if (['Row','Stack','Grid','Card','Details'].includes(type)) {
      const box = add(parent, type === 'Details' ? 'details' : 'section')
      if (type === 'Details') add(box, 'summary', p.label)
      if (p.gap) {
        const gap = p.gap === 'small' ? '6px' : p.gap === 'large' ? '18px' : '12px'
        box.style.gap = gap
        box.style.setProperty('--gap', gap)
      }
      if (type === 'Row' || type === 'Grid') {
        box.className = 'layout'
        if (type === 'Grid') {
          box.classList.add('grid')
          box.style.setProperty('--cols', p.columns || 2)
        } else if (children.some(child => child.type === 'Icon')) box.classList.add('icon-row')
      }
      if (p.title) add(box, 'strong', p.title)
      children.forEach(child => draw(box, child))
      return
    }
    // Every child of a layout owns one slot. In particular a metric's value must
    // stay with its label when its formatted currency grows or the phone narrows.
    parent = add(parent, 'section')
    const stat = type === 'Metric' || type === 'Progress'
    if (stat) parent.className = 'stat'
    const title = stat ? parent : add(parent, 'div', null, 'row')
    add(title, stat ? 'small' : 'span', p.label)
    if (['Slider', 'Toggle', 'Select', 'RadioGroup'].includes(type)) {
      const toggle = type === 'Toggle'
      const select = type === 'Select' || type === 'RadioGroup'
      const control = add(toggle ? title : parent, select ? 'select' : 'input')
      control.setAttribute('aria-label', p.label)
      if (select) {
        for (const choice of children) add(control, 'option', choice.props.label).value = choice.props.value
      } else if (toggle) control.type = 'checkbox'
      else Object.assign(control, {type: 'range', min: p.min, max: p.max, step: p.step})
      const output = type === 'Slider' && add(title, 'output')
      control.oninput = () => {
        state.set(p.bind, Number(toggle ? control.checked : control.value))
        refresh()
      }
      updates.push(() => {
        const value = state.get(p.bind) ?? p.default
        if (toggle) control.checked = Boolean(value)
        else control.value = value
        if (output) output.textContent = format(value) + (p.suffix || '')
      })
    } else if (type === 'Metric' || type === 'Progress') {
      const bar = type === 'Progress' && add(parent, 'progress')
      const output = add(bar ? title : parent, 'output', null, bar ? '' : 'metric')
      updates.push(() => {
        const value = number(p.value)
        if (bar) {
          bar.max = p.max ?? 1
          bar.value = Number.isFinite(value) ? value : 0
          output.textContent = format(value / bar.max, {style:'percent'})
        } else {
          const style = p.format === 'number' ? 'decimal' : (p.format || 'decimal')
          output.textContent = format(value, {style, currency: p.currency || 'USD'}) + (p.suffix || '')
        }
      })
    } else if (type === 'BarChart' || type === 'LineChart') {
      if (children.some(child => child.type !== 'Point')) throw Error('Unsupported series')
      const line = type === 'LineChart' && svgNode(svgNode(parent, 'svg', {viewBox:'0 0 300 110'}),
          'polyline', {fill:'none', stroke:'var(--accent)', 'stroke-width':3})
      const rows = children.map(({ props }) => {
        const row = add(parent, 'div', null, 'row')
        add(row, 'small', props.label)
        const output = add(row, 'output')
        const bar = !line && add(add(parent, 'div', null, 'track'), 'div', null, 'bar')
        return {output, bar, expr: props.value}
      })
      updates.push(() => {
        const values = rows.map(row => number(row.expr))
        const finite = values.filter(Number.isFinite)
        const minimum = Math.min(0, ...finite)
        const range = Math.max(p.max || 0, ...finite) - minimum || 1
        const points = []
        rows.forEach(({output, bar}, i) => {
          const value = values[i]
          output.textContent = format(value) + (p.suffix || '')
          if (!Number.isFinite(value)) { if (bar) bar.style.width = '0'; return }
          if (line) points.push((3 + 294 * i / Math.max(rows.length - 1, 1)) + ',' + (105 - 100 * (value - minimum) / range))
          else {
            bar.style.marginLeft = (100 * (Math.min(0, value) - minimum) / range) + '%'
            bar.style.width = 100 * Math.abs(value) / range + '%'
          }
        })
        if (line) line.setAttribute('points', points.join(' '))
      })
    } else throw Error('Unsupported UI component')
  }

  const nodes = JSON.parse(resolveActoviaUI(compiled, '{}'))
  nodes.forEach(node => draw(document.body, node))
  refresh()
  decorateSources(document.body, sources)
  window.rendered = true
  new ResizeObserver(() => {
    document.title = 'height=' + document.body.offsetHeight
  }).observe(document.body)
}
