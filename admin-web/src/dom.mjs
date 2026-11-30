export function el(tag, attrs = {}, ...children) {
  const node = document.createElement(tag);
  for (const [name, value] of Object.entries(attrs)) {
    if (value === null || value === undefined) continue;
    if (/^on/i.test(name) || name.toLowerCase() === 'srcdoc') throw new TypeError('Unsafe element attribute');
    if (typeof value === 'boolean' && !/^(aria|data)-/.test(name)) {
      if (value) node.setAttribute(name, '');
    } else {
      node.setAttribute(name, String(value));
    }
  }
  for (const child of children.flat(Infinity)) {
    if (child instanceof Node) node.append(child);
    else if (typeof child === 'string' || typeof child === 'number') node.append(document.createTextNode(child));
  }
  return node;
}
