/**
 * 局部打印。
 *
 * 行为与原先使用的 vue-print-nb 保持一致：把当前页面可读取的样式表
 * （<link> + document.styleSheets 中的 CSSOM 规则）和指定节点的克隆写入隐藏 iframe，
 * 再由 iframe 触发打印。这样页面里的 @media print 规则（如聊天记录打印样式）会原样生效。
 */
const getStyleText = () => {
  let style = ''
  const sheets = document.styleSheets
  for (let i = 0; i < sheets.length; i++) {
    try {
      const rules = sheets[i].cssRules || sheets[i].rules
      if (!rules) continue
      for (let j = 0; j < rules.length; j++) {
        style += rules[j].cssText
      }
    } catch (e) {
      // 跨域样式表（如外部字体 CSS）无法读取 cssText，会通过上面的 <link> 重新引入
    }
  }
  return style
}

// 复制节点，同时把 input/select/textarea 的当前值同步到克隆节点
const cloneWithFormState = (source) => {
  const copy = source.cloneNode(true)
  const srcInputs = source.querySelectorAll('input, select, textarea')
  const copyInputs = copy.querySelectorAll('input, select, textarea')
  for (let i = 0; i < srcInputs.length; i++) {
    const src = srcInputs[i]
    const dst = copyInputs[i]
    if (!dst) continue
    if (src.tagName === 'INPUT') {
      if (src.type === 'radio' || src.type === 'checkbox') {
        if (src.checked) dst.setAttribute('checked', 'checked')
      } else {
        dst.setAttribute('value', src.value)
      }
    } else if (src.tagName === 'SELECT') {
      dst.selectedIndex = src.selectedIndex
    } else if (src.tagName === 'TEXTAREA') {
      dst.textContent = src.value
    }
  }
  return copy
}

export function printElement (id, popTitle = '打印预览') {
  const source = document.getElementById(id)
  if (!source) return

  const iframe = document.createElement('iframe')
  iframe.setAttribute('id', `printArea_${Date.now()}`)
  iframe.style.border = '0px'
  iframe.style.position = 'absolute'
  iframe.style.width = '0px'
  iframe.style.height = '0px'
  iframe.style.right = '0px'
  iframe.style.top = '0px'
  document.body.appendChild(iframe)

  let doc = null
  try {
    doc = iframe.contentDocument || (iframe.contentWindow && iframe.contentWindow.document)
  } catch (e) {
    doc = null
  }
  if (!doc) {
    if (iframe.parentNode) iframe.parentNode.removeChild(iframe)
    window.print()
    return
  }

  const links = Array.prototype.map
    .call(document.querySelectorAll('link'), (item) => {
      if ((item.href || '').indexOf('.css') >= 0) {
        return `<link type="text/css" rel="stylesheet" href="${item.href}" >`
      }
      return ''
    })
    .join('')
  const style = getStyleText()
  const body = cloneWithFormState(source).outerHTML

  doc.open()
  doc.write(`<!DOCTYPE html><html><head><title>${popTitle}</title>${links}<style type="text/css">${style}</style></head><body>${body}</body></html>`)
  doc.close()

  let printed = false
  const cleanup = () => {
    setTimeout(() => {
      if (iframe.parentNode) iframe.parentNode.removeChild(iframe)
    }, 100)
  }
  const doPrint = () => {
    if (printed) return
    printed = true
    const win = iframe.contentWindow
    if (!win) {
      cleanup()
      return
    }
    if (win.addEventListener) {
      win.addEventListener('afterprint', cleanup, { once: true })
    }
    try {
      win.focus()
      win.print()
    } finally {
      // 部分浏览器 print() 不阻塞且不触发 afterprint，兜底清理
      setTimeout(cleanup, 60000)
    }
  }

  const win = iframe.contentWindow
  if (win && win.addEventListener) {
    win.addEventListener('load', doPrint, { once: true })
  }
  // 等待 iframe 内图片加载（头像等），避免打印预览缺图；最多等待 1 秒
  const images = Array.prototype.slice.call(doc.images || [])
  if (images.length > 0) {
    let pending = images.length
    const imageDone = () => {
      pending--
      if (pending <= 0) doPrint()
    }
    images.forEach((img) => {
      if (img.complete) {
        imageDone()
      } else {
        img.addEventListener('load', imageDone, { once: true })
        img.addEventListener('error', imageDone, { once: true })
      }
    })
  }
  setTimeout(doPrint, 1000)
}
