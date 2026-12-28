'use strict';

(() => {
  const $ = (selector, root = document) => root.querySelector(selector);
  const all = (selector, root = document) => [...root.querySelectorAll(selector)];
  const icon = name => '<svg class="icon" aria-hidden="true"><use href="#i-' + name + '"/></svg>';
  const num = x => String(x).padStart(2, '0');
  const wrap = (n, size) => ((n % size) + size) % size;
  const clamp = (n, low = 0, high = 1) => Math.min(high, Math.max(low, n));
  const press = (items, index) => items.forEach((item, i) => item.setAttribute('aria-pressed', i === index));
  const frame = (items, index) => items.forEach((item, i) => item.classList.toggle('show', i === index));
  const html = document.documentElement;
  const reduce = matchMedia('(prefers-reduced-motion: reduce)');
  const phone = matchMedia('(max-width: 760px)');
  const motion = $('#motion');
  let optedOut = false;
  try { optedOut = localStorage.getItem('ar-motion') === 'off'; } catch {}
  let quiet = reduce.matches || optedOut;
  const curve = 'cubic-bezier(.2,.72,.16,1)';
  const animate = (elem, frames, duration, options) => {
    if (!quiet && elem.animate) {
      elem.getAnimations().filter(anim => !anim.animationName && !anim.transitionProperty).forEach(anim => anim.cancel());
      return elem.animate(frames, {duration, easing: curve, fill: 'backwards', ...options});
    }
  };
  const seen = elem => {
    const r = elem.getBoundingClientRect();
    return r.width > 0 && r.bottom > 0 && r.top < innerHeight && r.right > 0 && r.left < innerWidth;
  };
  // One real RAF owner per animation. A delay really leaves the printed
  // value alone; cancellation never schedules a callback after ownership ends.
  const liveTweens = new Set();
  function tween(from, to, duration, step, delay = 0, complete = () => {}) {
    let id = 0, stopped = false;
    const origin = performance.now() + delay;
    const stop = settle => {
      if (stopped) return;
      stopped = true;
      cancelAnimationFrame(id);
      liveTweens.delete(stop);
      if (settle) step(to);
      complete();
    };
    const tick = now => {
      if (stopped) return;
      if (now < origin) { id = requestAnimationFrame(tick); return; }
      const t = clamp((now - origin) / duration);
      step(from + (to - from) * (1 - (1 - t) ** 3));
      if (t < 1) id = requestAnimationFrame(tick); else stop(false);
    };
    liveTweens.add(stop);
    id = requestAnimationFrame(tick);
    return stop;
  }
  // A first-view demonstration is never a second writer of an interactive
  // slider. Mark it once per page, retain the user's actual chosen value,
  // and cancel on focus, touch, keyboard, navigation or reduced motion.
  const demos = new Map(), demonstrated = new WeakSet(), touched = new WeakSet();
  function stopDemo(input, settle = false) {
    const stop = demos.get(input);
    if (stop) stop(settle && !touched.has(input));
  }
  function takeSlider(event) {
    const input = event.target;
    if (!(input instanceof HTMLInputElement) || input.type !== 'range') return;
    touched.add(input);
    stopDemo(input);
  }
  ['pointerdown','keydown','focusin','input'].forEach(type => document.addEventListener(type,takeSlider,true));
  function demonstrate(input, from, duration, delay) {
    if (quiet || demonstrated.has(input) || touched.has(input)) return;
    demonstrated.add(input);
    const to = Number(input.value);
    const stop = tween(from, to, duration, value => {
      input.value = value;
      input.oninput?.();
    }, delay, () => demos.delete(input));
    demos.set(input,stop);
  }
  // Shared-element transitions are visual only. A superseded callback has
  // no authority to open/close a dialog or to reparent a picture. If reduced
  // motion is toggled mid-flight, complete the intended DOM action once.
  let carrying = null;
  function clearCarry(op) {
    for (const element of new Set([op.from,op.to]))
      if (element?.style.viewTransitionName === op.name) element.style.viewTransitionName = '';
    if (!carrying || carrying === op) html.classList.remove('carrying');
  }
  function applyCarry(op) {
    if (op.applied) return;
    op.applied = true;
    return op.update();
  }
  function stopCarry(settle = false) {
    const op = carrying;
    if (!op) return;
    carrying = null;
    if (settle) Promise.resolve(applyCarry(op)).catch(() => {});
    op.change?.skipTransition();
    clearCarry(op);
  }
  function carry(name, from, to, update) {
    stopCarry(false);
    if (quiet || !document.startViewTransition || !from || !seen(from)) { update(); return; }
    const op = {name, from, to, update, applied:false, change:null};
    carrying = op;
    html.classList.add('carrying');
    from.style.viewTransitionName = name;
    try {
      op.change = document.startViewTransition(async () => {
        if (carrying !== op) return;
        from.style.viewTransitionName = '';
        await applyCarry(op);
        if (carrying === op && to.isConnected) to.style.viewTransitionName = name;
      });
    } catch {
      stopCarry(true); return;
    }
    op.change.ready.catch(() => {});
    op.change.updateCallbackDone.catch(() => {});
    op.change.finished.catch(() => {}).then(() => {
      if (carrying !== op) return;
      carrying = null;
      clearCarry(op);
    });
  }

  // Modal focus and Escape handling are native. Let a backdrop click close the drawer.
  const menu = $('#navigation');
  $('#menu').onclick = () => menu.showModal();
  all('dialog').forEach(dialog => {
    dialog.leave = () => dialog.close();
    $('.close', dialog).onclick = () => dialog.leave();
    dialog.addEventListener('cancel', event => {event.preventDefault();dialog.leave();});
    dialog.addEventListener('click', event => {
      if (event.target !== dialog) return;
      const box = dialog.getBoundingClientRect();
      if (event.clientX < box.left || event.clientX > box.right ||
          event.clientY < box.top || event.clientY > box.bottom) dialog.leave();
    });
    dialog.addEventListener('close', () => { schedule(); runBelt(); });
  });
  all('a', menu).forEach(link => link.addEventListener('click', () => menu.close()));

  // A quiet opening frame. Change scenes only on an explicit gesture.
  const covers = all('.cinema img'), thumbs = all('.thumbnails button');
  const hero = $('#top'), counter = $('.counter'), reel = $('.reel');
  let current = 0;
  const pointerMotion = matchMedia('(hover:hover) and (pointer:fine) and (min-width:941px)');
  const cinema = $('.cinema');
  let pendingPan = 0;
  function pan(x,y) {
    cancelAnimationFrame(pendingPan);
    pendingPan = requestAnimationFrame(() => {
      cinema.style.setProperty('--pan-x', x + 'px');
      cinema.style.setProperty('--pan-y', y + 'px');
    });
  }
  hero.addEventListener('pointermove', e => {
    if (!quiet && pointerMotion.matches && e.pointerType === 'mouse')
      pan((.5 - e.clientX/innerWidth)*12, (.5 - e.clientY/innerHeight)*8);
  },{passive:true});
  hero.addEventListener('pointerleave',() => pan(0,0));
  const leak = document.createElement('i');
  leak.className = 'leak';
  cinema.append(leak);
  // The shutter opens from the side the reel is moving towards, with a line of light on its edge.
  function shutter(direction) {
    const right = direction > 0, timing = {easing:'cubic-bezier(.6,.02,.18,1)'};
    animate(covers[current], [{clipPath: right ? 'inset(0 0 0 100%)' : 'inset(0 100% 0 0)'}, {clipPath:'inset(0)'}], 1050, timing);
    const edge = [{transform:'translateX(100vw)'}, {transform:'translateX(0)'}];
    if (!right) edge.reverse();
    animate(leak, edge.map((step,i) => ({...step, opacity:i ? 0 : 1})), 1050, timing);
  }
  function goCover(value) {
    const next = wrap(value, covers.length), changed = next !== current;
    const direction = value < current ? -1 : 1;
    current = next;
    frame(covers, current);
    if (changed) {
      for (const cover of covers) cover.getAnimations().filter(anim => !anim.animationName && !anim.transitionProperty).forEach(anim => anim.cancel());
      shutter(direction);
    }
    hero.classList.toggle('summer',current === 2);
    press(thumbs, current);
    counter.style.setProperty('--frame', current * 100 + '%');
    $('b', counter).textContent = num(current + 1);
    animate($('b', counter), [{opacity: 0, transform:'translateY(5px)'}, {opacity:1, transform:'none'}], 320);
  }
  thumbs.forEach((el,i) => el.onclick = () => goCover(i));
  $('.reel-prev').onclick = () => goCover(current - 1);
  $('.reel-next').onclick = () => goCover(current + 1);
  function arrows(element, action) {
    element.addEventListener('keydown', e => {
      if (e.target.matches('input,select') || e.altKey || e.metaKey || e.ctrlKey) return;
      if (['ArrowLeft','ArrowRight'].includes(e.key)) {
        e.preventDefault();
        action(e.key === 'ArrowLeft' ? -1 : 1);
      }
    });
  }
  arrows(reel, direction => goCover(current + direction));
  function swipe(element, action) {
    let start;
    element.addEventListener('touchstart', e => {
      start = e.touches.length === 1 && !e.target.closest('input,a,button') ? e.touches[0] : null;
    }, {passive:true});
    element.addEventListener('touchend', e => {
      if (!start) return;
      const dx = e.changedTouches[0].clientX - start.clientX;
      const dy = e.changedTouches[0].clientY - start.clientY;
      start = null;
      if (Math.abs(dx) > 46 && Math.abs(dx) > Math.abs(dy)*1.55) action(dx < 0 ? 1 : -1);
    }, {passive:true});
  }
  swipe(hero, direction => goCover(current + direction));

  // Original aspect ratios and print borders matter. Only the lake is registered.
  const scenes = [
    {
      alt: '清晨湿漉漉的街道', original: 'rain', source: '雨停了，路灯还亮着。先看车身和树影里能辨出多少细节，再看看水洼里的光。',
      note: '作者实拍。两版成片各自保留片边、裁切与冲印设置。',
      versions: [
        ['tungsten', '800T', 'cinestill_800t', '雨刚停，街灯在柏油路上拖出一道金色的倒影。看灯芯周围的暖色，再看停着的汽车上细细的一道反光。'],
        ['velvia', 'Velvia 100', 'fujifilm_velvia_100', '同一条街，树梢间的天色更蓝了。留意路面上最亮的那一小块，看看灯光和阴影在哪里分开。']
      ]
    },
    {
      alt: '冬日阳光下的水榭与垂柳', original: 'pond', source: '天空里还有一点薄云，屋檐下能看出门窗的轮廓。记住这两处，再换上 C200。',
      note: '作者实拍。C200 成片保留齿孔片边，取景范围与原图略有不同。',
      versions: [
        ['c200', 'C200', 'fujifilm_c200', '阳光把柳枝染成了金色，屋檐下却藏着一片冷影。沿着树枝往下看，暖色一路延伸到水面。']
      ]
    },
    {
      alt: '高山湖泊与木栈桥', original: 'lake', source: '先找出远山上最亮的一处积雪。回到成片，拖动分界线，看积雪、湖水与树林的明暗各变了多少。',
      note: '应用引导示例。左右拖动分界线，左侧为原图，右侧为 Velvia 50 直扫。',
      versions: [
        ['slide', 'Velvia 50', 'fujifilm_velvia_50', '湖水变得深蓝，松林的阴影也浓了。把分界线移过雪山，看看亮部还留有多少纹理。']
      ]
    }
  ];
  const byID = new Map(materials.map(s => [s.id, s]));
  const sceneButtons = all('.scenes button');
  const view = $('#print-view'), viewer = $('#viewer'), mount = $('.mount');
  const treatments = $('#treatments'), peek = $('#peek'), wipe = $('#wipe');
  const base = $('#original'), result = $('#exposed');
  let scene = 0, version = 1, lastPrint = 1;
  function updateSplit() {
    view.style.setProperty('--split', wipe.value + '%');
    wipe.setAttribute('aria-valuetext', '原图 ' + wipe.value + '%，成片 ' + (100 - wipe.value) + '%');
  }
  wipe.oninput = updateSplit;
  const developing = [
    {opacity:0, filter:'brightness(2.2) contrast(.3) sepia(.75) blur(5px)'},
    {opacity:1, filter:'brightness(1.45) contrast(.62) sepia(.5) blur(1.5px)', offset:.38},
    {opacity:1, filter:'brightness(1) contrast(1) sepia(0) blur(0)'}
  ];
  function showPrint(v, changeScene = false) {
    const data = scenes[scene];
    version = wrap(v, data.versions.length + 1);
    if (version) lastPrint = version;
    const [src, , stockID, description] = data.versions[lastPrint - 1];
    const stock = byID.get(stockID);
    const source = version === 0, split = !source && scene === 2;
    if (changeScene || !split) stopDemo(wipe,true);
    base.src = data.original + '.webp';
    base.alt = data.alt + '原图';
    if (result.getAttribute('src') !== src + '.webp') {
      result.src = src + '.webp';
      animate(result, developing, 1050, {easing:'cubic-bezier(.3,.1,.25,1)'});
    }
    result.alt = data.alt + ' · ' + stock.name;
    base.setAttribute('aria-hidden', !source && !split);
    result.setAttribute('aria-hidden', source);
    $('#wipe-ui').hidden = !split;
    view.classList.toggle('source', source);
    view.classList.toggle('split', split);
    $('.frame-no').textContent = 'FRAME  /  ' + num(scene + 1);
    $('#proof-type').textContent = source ? 'ORIGINAL　 /　 原图' : stock.type + '　 /　 ' + stock.speed;
    $('#proof-title').textContent = source ? ['雨后街头','冬日水榭','高山湖泊'][scene] : stock.name;
    $('#proof-title').classList.toggle('chinese', source);
    $('#proof-desc').textContent = source ? data.source : description;
    $('#proof-note').textContent = data.note;
    $('#large-title').textContent = source ? '原图' : stock.name;
    $('#about-stock').hidden = source;
    $('#about-stock').onclick = () => showMaterial(stockID);
    peek.setAttribute('aria-pressed',source);
    $('span', peek).textContent = source ? '返回成片' : '查看原图';
    if (changeScene) {
      press(sceneButtons, scene);
      updateSplit();
      treatments.replaceChildren();
      [[data.original,'原图'], ...data.versions].forEach(([image,label],index) => {
        const b = document.createElement('button');
        b.innerHTML = '<img src="' + image + '.webp" alt="">' + label;
        b.onclick = () => showPrint(index);
        treatments.append(b);
        animate(b, [{opacity:.93, transform:'translateY(5px)'}, {opacity:1, transform:'none'}], 260, {delay:index*24});
      });
      glideTabs();
      if (split) demonstrate(wipe, 82, 1250, 420);
    }
    press([...treatments.children], version);
    animate($('#proof-title').parentElement, [{opacity:.1, transform:'translateY(8px)'},{opacity:1, transform:'none'}], 460);
  }
  // One underline travels between the scene tabs.
  const tabs = $('.scenes'), marker = document.createElement('i');
  marker.className = 'marker';
  tabs.append(marker);
  tabs.classList.add('gliding');
  function glideTabs() {
    const tab = sceneButtons[scene], left = parseFloat(getComputedStyle(tab).paddingLeft) || 0;
    marker.style.width = Math.max(0, tab.offsetWidth - left * 2) + 'px';
    marker.style.transform = 'translateX(' + (tab.offsetLeft + left) + 'px)';
  }
  function selectScene(index) { scene = index; showPrint(1, true); }
  sceneButtons.forEach((button, i) => button.onclick = () => selectScene(i));
  const stepVersion = direction => {
    setLens(false);
    showPrint(version + direction);
  };
  swipe(view, stepVersion);
  arrows(viewer, stepVersion);
  $('#large-prev').onclick = () => stepVersion(-1);
  $('#large-next').onclick = () => stepVersion(1);
  $('#enlarge').onclick = () => carry('print', view, view, () => {
    $('#large-stage').append(view);
    if (!viewer.open) viewer.showModal();
  });
  function returnPrint() {
    setLens(false);
    if (view.parentElement !== mount) mount.prepend(view);
  }
  viewer.leave = () => carry('print', view, view, () => { returnPrint(); if (viewer.open) viewer.close(); });
  viewer.addEventListener('close', returnPrint);
  const zoom = $('#zoom'), glass = $('#glass'), enlargement = $('.enlargement');
  let point = [.5,.5];
  function locateLens(x,y) {
    const area = view.getBoundingClientRect(), canvas = glass.getBoundingClientRect();
    if (!area.width || !area.height) return;
    point = [clamp(x),clamp(y)];
    const px = area.width * point[0], py = area.height * point[1];
    glass.style.setProperty('--x', area.left - canvas.left + px + 'px');
    glass.style.setProperty('--y', area.top - canvas.top + py + 'px');
    glass.style.setProperty('--tx',-px*2 + 'px');
    glass.style.setProperty('--ty',-py*2 + 'px');
    enlargement.style.width = area.width*2 + 'px';
    enlargement.style.height = area.height*2 + 'px';
  }
  function setLens(enabled) {
    glass.hidden = !enabled;
    wipe.disabled = enabled;
    zoom.setAttribute('aria-pressed',enabled);
    if (!enabled) return;
    const [before,after] = all('img',enlargement);
    before.src = base.src;
    after.src = result.src;
    enlargement.style.setProperty('--seam',version === 0 ? '100%' : scene === 2 ? wipe.value+'%' : '0%');
    locateLens(.5,.5);
    glass.focus({preventScroll:true});
  }
  zoom.onclick = () => setLens(glass.hidden);
  glass.onpointerdown = e => { glass.setPointerCapture(e.pointerId); moveLens(e); };
  glass.onpointermove = moveLens;
  function moveLens(e) {
    const r = view.getBoundingClientRect();
    locateLens((e.clientX-r.left)/r.width,(e.clientY-r.top)/r.height);
  }
  glass.onkeydown = e => {
    if (!e.key.startsWith('Arrow')) return;
    e.preventDefault(); e.stopPropagation();
    const d = e.shiftKey ? .12 : .032;
    locateLens(point[0]+(e.key === 'ArrowLeft' ? -d : e.key === 'ArrowRight' ? d : 0),
      point[1]+(e.key === 'ArrowUp' ? -d : e.key === 'ArrowDown' ? d : 0));
  };
  window.addEventListener('resize',() => { if (!glass.hidden) locateLens(...point); });
  // A short tap latches the source. A longer press shows it momentarily.
  let held = false, wait;
  function releasePeek() {
    clearTimeout(wait);
    if (held) view.classList.remove('holding');
  }
  peek.onpointerdown = e => {
    if (!e.isPrimary || e.button !== 0) return;
    held = false;
    if (!version) return;
    peek.setPointerCapture(e.pointerId);
    wait = setTimeout(() => { held = true; view.classList.add('holding'); }, 180);
  };
  peek.onpointerup = peek.onpointercancel = peek.onlostpointercapture = releasePeek;
  peek.oncontextmenu = e => e.preventDefault();
  peek.onclick = e => { if (!held || e.detail === 0) showPrint(version ? 0 : lastPrint); held = false; };
  selectScene(location.hash === '#wipe' ? 2 : 0);
  window.addEventListener('hashchange', () => {
    if (location.hash === '#wipe') { selectScene(2); view.scrollIntoView({block:'center'}); }
  });

  // Film archive. All data is local and the two push variants share the parent artwork.
  const films = materials.filter(s => s.type !== '印材');
  const media = materials.filter(s => s.type === '印材');
  const pack = id => 'stock/' + id.replace(/_push[12]$/, '') + '.webp';
  const detail = $('#detail'), pair = $('#pair'), route = $('#render-route');
  const values = all('.swatches>div');
  const patches = ['中灰','松绿','叶绿','翠绿','黄绿'];
  function swatches(root, rgb) {
    root.replaceChildren(...rgb.split(' ').map((hex, i) => {
      const tile = document.createElement('b');
      tile.style.background = '#' + hex;
      tile.title = patches[i] + ' #' + hex.toUpperCase();
      tile.setAttribute('role', 'img');
      tile.setAttribute('aria-label', tile.title);
      return tile;
    }));
  }
  swatches(values[0],chartInput);
  let origin = null;
  detail.leave = () => {
    const target = origin?.isConnected && seen(origin) ? origin : null;
    if (target) carry('pack', $('#box'), target, () => { if (detail.open) detail.close(); });
    else {stopCarry(false);if (detail.open) detail.close();}
  };
  // The package itself travels from the shelf or the index into the drawer.
  function openMaterial(id, picture) {
    origin = picture;
    const box = $('#box');
    showMaterial(id, null, open => carry('pack', picture, box, async () => {
      open();
      if (box.decode) await Promise.race([box.decode().catch(() => {}), new Promise(done => setTimeout(done, 160))]);
    }));
  }
  function showMaterial(id, from, reveal) {
    const s = byID.get(id);
    const isPrint = s.type === '印材', pool = isPrint ? media : films;
    $('#code').textContent = (isPrint ? 'PRINT' : 'FILM') + '  /  ' + num(pool.indexOf(s) + 1) + ' OF ' + pool.length;
    $('#box').src = pack(id);
    $('#box').alt = s.name + ' 包装';
    $('#material-label').textContent = [s.type, s.speed, s.lab && 'Film Lab', id.includes('push') && '迫冲'].filter(Boolean).join('　·　');
    $('#material-name').textContent = s.name;
    $('#story').textContent = s.description;
    if (from || s.print) {
      const other = byID.get(from || s.print);
      pair.innerHTML = '<small>' + (from ? '返回胶片' : '默认印材') + '</small><button><img src="' + pack(other.id) + '" alt=""><span>' + other.name + '</span>' + icon(from ? 'prev' : 'next') + '</button>';
      $('button', pair).onclick = () => showMaterial(other.id, from ? null : id);
    } else {
      pair.textContent = isPrint ? '印放介质 · 单独计入 13 种印材' : '默认输出　/　正片直接扫描';
    }
    $('#chips').hidden = !s.chips;
    if (s.chips) {
      route.onchange = () => {
        swatches(values[1], s.chips[Number(route.value)]);
        [...values[1].children].forEach((tile,i) =>
          animate(tile, [{clipPath:'inset(100% 0 0)'},{clipPath:'inset(0)'}], 420, {delay:i*45}));
      };
      route.onchange();
    }
    const open = () => {
      if (!detail.open) detail.showModal();
      else $('.close', detail).focus({preventScroll:true});
      detail.scrollTop = 0;
      [$('#material-label'),$('#material-name'),$('#story'),pair,$('#chips')].forEach((el,i) => {
        const interactive=!!el.querySelector('button,input,select,a');
        animate(el,[{opacity:interactive ? .94 : 0,transform:interactive?'translateY(5px)':'translateY(18px)'},{opacity:1,transform:'none'}],interactive?260:520,{delay:interactive?0:90+i*55});
      });
    };
    if (reveal && !detail.open) { reveal(open); return; }
    stopCarry(false);
    if (!reveal) origin = null;
    open();
    animate($('#box'), [{opacity:0,transform:'perspective(700px) rotateY(-70deg) rotate(2deg)'},{opacity:1,transform:'perspective(700px) rotateY(0) rotate(-3deg)'}], 640);
  }

  const query = $('#query'), kind = $('#kind'), results = $('#results'), expand = $('#expand');
  const simplify = value => value.normalize('NFKC').toLowerCase().replace(/[\s_().+\-]/g, '');
  let expanded = false;
  // Rows are kept between searches, so a film that still matches can move to its new place.
  const rows = new Map();
  function stockRow(s) {
    if (rows.has(s.id)) return rows.get(s.id);
    const row = document.createElement('button');
    row.className = 'stock';
    row.setAttribute('aria-haspopup','dialog');
    const sub = [s.type,s.speed,s.lab && 'Film Lab'].filter(Boolean).join(' · ');
    row.innerHTML = '<img loading="lazy" width="384" height="216" alt="" src="' + pack(s.id) + '"><span><strong>' + s.name + '</strong><small>' + sub + '</small></span>' + icon('plus');
    row.onclick = () => openMaterial(s.id, $('img', row));
    rows.set(s.id, row);
    return row;
  }
  function arrange(next) {
    const places = new Map();
    if (!quiet) for (const row of results.children) places.set(row, row.getBoundingClientRect());
    const focus = document.activeElement, retained = new Set(next);
    // Keep original live nodes whenever possible, including an active
    // keyboard focus. Only remove rows that really left the result set.
    for (const row of [...results.children]) if (!retained.has(row)) row.remove();
    next.forEach((row,i) => {if (results.children[i] !== row) results.insertBefore(row,results.children[i] || null);});
    if (focus && retained.has(focus) && document.activeElement !== focus) focus.focus({preventScroll:true});
    if (quiet) return;
    const moves = next.map(row => [row,places.get(row),row.getBoundingClientRect()]);
    let entering = 0;
    for (const [row, was, now] of moves) {
      if (now.top > innerHeight + 60 || now.bottom < -60 || row === focus) continue;
      if (!was) animate(row, [{opacity:.93,transform:'translateY(6px)'},{opacity:1,transform:'none'}], 260, {delay:Math.min(entering++,5)*24});
      else if (was.left !== now.left || was.top !== now.top)
        animate(row, [{transform:'translate(' + clamp(was.left-now.left,-12,12) + 'px,' + clamp(was.top-now.top,-12,12) + 'px)'},{transform:'none'}], 260);
    }
  }
  function list() {
    const isPrint = kind.value === '印材', pool = isPrint ? media : films;
    const q = simplify(query.value);
    const filtered = pool.filter(s => {
      if (kind.value === 'lab' ? !s.lab : (kind.value && s.type !== kind.value)) return false;
      const words = [s.name,s.id,s.speed,s.type,s.lab && 'Film Lab',byID.get(s.print)?.name || (!isPrint && '直接扫描')];
      return !q || words.some(w => w && simplify(w).includes(q));
    });
    const count = filtered.length, limit = 6;
    const shown = expanded ? filtered : filtered.slice(0,limit);
    $('#count').textContent = count + ' / ' + pool.length + (isPrint ? ' 种' : ' 款');
    arrange(shown.map(stockRow));
    if (!count) {
      results.innerHTML = '<p>没有找到匹配的材料。试试其他名称，或清除筛选。</p>';
      animate(results.firstChild, [{opacity:0,transform:'translateY(12px)'},{opacity:1,transform:'none'}], 380);
    }
    expand.hidden = count > 0 && count <= limit;
    expand.setAttribute('aria-expanded',expanded);
    expand.innerHTML = !count ? '清除筛选' + icon('x') : (expanded ? '收起列表' : '浏览全部 ' + count + (isPrint ? ' 种印材' : ' 款胶片')) + icon('plus');
    expand.onclick = () => {
      if (!count) { query.value = ''; kind.value = ''; }
      expanded = !expanded && !!count;
      list();
      if (expanded) results.children[limit]?.focus({preventScroll:true});
      else {
        query.focus({preventScroll:true});
        $('.finder').scrollIntoView({block:'start'});
      }
    };
  }
  query.oninput = kind.onchange = () => { expanded = false; list(); };
  list();

  // A single set of focusable covers loops around the viewport. Advance by elapsed
  // time, not by rendered frame count. Never intercept vertical wheel scrolling.
  const featured = [
    'kodak_portra_400','fujifilm_velvia_50','cinestill_800t','kodak_gold_200','ilford_delta_3200',
    'kodak_vision3_250d','lab_silver_r','fujifilm_pro_400h','kodak_tri_x_400','fujifilm_c200',
    'ilford_hp5_plus_400','lab_prism_64','kodak_ektar_100','fujifilm_provia_100f','kodak_ektachrome_100'
  ];
  const track = $('.track'), belt = $('.belt'), stop = $('#shelf-pause');
  let paused = quiet, hover = false, focused = false, visible = false, pointer = null;
  let velocity = 0, stride = 1, offset = .38, previous = 0, running = 0, destination = null;
  let settling = 0, suppress = false;
  const boxes = featured.map(id => {
    const b = document.createElement('button');
    b.setAttribute('aria-haspopup','dialog');
    b.innerHTML = '<img loading="lazy" alt="' + byID.get(id).name + '" width="384" height="216" src="' + pack(id) + '">';
    b.onclick = e => { if (!suppress || !e.detail) openMaterial(id, $('img', b)); };
    belt.append(b);
    return b;
  });
  let lean = 0, placed = offset;
  function positionBelt() {
    // Boxes lean into the direction of travel, and settle as the strip slows down.
    const target = quiet ? 0 : clamp((offset - placed) * 34, -7, 7);
    placed = offset;
    lean += (target - lean) * .16;
    if (Math.abs(lean) < .02) lean = 0;
    belt.style.setProperty('--lean', lean.toFixed(2) + 'deg');
    const shift = wrap(offset,boxes.length);
    belt.style.transform = 'translate3d(' + (-shift * stride) + 'px,0,0)';
    boxes.forEach((box,i) => {
      const move = i - shift < -1 ? boxes.length * stride + 'px' : '';
      if (box.style.translate !== move) box.style.translate = move;
    });
  }
  function measureBelt() {
    const computed = getComputedStyle(belt);
    stride = parseFloat(getComputedStyle(boxes[0]).width) + parseFloat(computed.columnGap);
    positionBelt();
  }
  function canPlay() { return !paused && !hover && !focused && !pointer; }
  function moveBelt(time) {
    running = 0;
    if (!visible || document.hidden || pointer || $('dialog[open]')) { previous = 0; return; }
    const delta = previous ? clamp((time - previous)/1000,0,.05) : 0;
    previous = time;
    if (destination !== null) {
      offset += (destination - offset) * (1 - Math.exp(-delta * 10));
      if (Math.abs(destination - offset) < .002) { offset = destination; destination = null; }
    } else if (Math.abs(velocity) > .012) {
      offset += velocity * delta;
      velocity *= Math.exp(-delta * 5);
    } else if (canPlay()) {
      if (time > settling) offset += delta * 23 / stride;
    } else { previous = 0; return; }
    positionBelt();
    runBelt();
  }
  function runBelt() {
    if (visible && !running && !document.hidden) running = requestAnimationFrame(moveBelt);
  }
  function pauseBelt(value) {
    paused = value;
    stop.setAttribute('aria-label', paused ? '启动自动滚动' : '暂停自动滚动');
    stop.innerHTML = icon(paused ? 'play' : 'pause');
    if (paused) velocity = 0;
    runBelt();
  }
  function advance(step) {
    const target = (destination ?? offset) + step;
    velocity = 0;
    if (quiet) { offset = target; positionBelt(); }
    else destination = target;
    settling = performance.now() + 1150;
    runBelt();
  }
  stop.onclick = () => pauseBelt(!paused);
  $('#shelf-prev').onclick = () => advance(-1);
  $('#shelf-next').onclick = () => advance(1);
  track.onpointerenter = e => { hover = e.pointerType === 'mouse'; };
  track.onpointerleave = () => { hover = false; runBelt(); };
  track.addEventListener('focusin', e => {
    if (!e.target.matches(':focus-visible')) return;
    focused = true;
    destination = null;
    velocity = 0;
    const node = e.target.closest('button');
    if (node) {
      track.scrollLeft = 0;
      const r = node.getBoundingClientRect();
      if (r.left < 8 || r.right > innerWidth - 8) {
        offset = boxes.indexOf(node) - (innerWidth - node.offsetWidth)/(2*stride);
        positionBelt();
      }
    }
  });
  track.addEventListener('focusout', () => { focused = false; runBelt(); });
  arrows(track, dir => {
    const next = wrap(boxes.indexOf(document.activeElement) + dir,boxes.length);
    boxes[next].focus({preventScroll:true});
  });
  track.onpointerdown = e => {
    if (!e.isPrimary || e.button !== 0) return;
    suppress = false;
    velocity = 0; destination = null;
    pointer = { x: e.clientX, last: e.clientX, time: e.timeStamp, id:e.pointerId, start:offset };
  };
  track.onpointermove = e => {
    if (!pointer || pointer.id !== e.pointerId) return;
    if (!suppress && Math.abs(pointer.x - e.clientX) < 5) return;
    if (!suppress) {
      suppress = true;
      track.classList.add('grab');
      track.setPointerCapture(e.pointerId);
    }
    offset = pointer.start + (pointer.x - e.clientX)/stride;
    const speed = (pointer.last - e.clientX) / Math.max(5,e.timeStamp - pointer.time) * 1000 / stride;
    velocity = clamp(.5 * velocity + .5 * speed, -7, 7);
    pointer.time = e.timeStamp; pointer.last = e.clientX;
    positionBelt();
  };
  function endDrag(e) {
    if (!pointer || pointer.id !== e.pointerId) return;
    if (e.type === 'pointercancel' || e.timeStamp - pointer.time > 110 || quiet) velocity = 0;
    pointer = null;
    settling = performance.now() + 1300;
    track.classList.remove('grab');
    runBelt();
  }
  window.addEventListener('pointerup',endDrag);
  window.addEventListener('pointercancel',endDrag);
  track.onlostpointercapture = endDrag;
  measureBelt();
  let shelved = false;
  new IntersectionObserver(([entry]) => {
    visible = entry.isIntersecting;
    if (visible && !shelved) {
      shelved = true;
      boxes.filter(seen).forEach((box,i) =>
        animate(box, [{opacity:0,transform:'translateY(90px) rotate(' + (i % 2 ? 14 : -14) + 'deg) scale(.86)'},{opacity:1}], 900, {delay:i*70}));
    }
    runBelt();
  }).observe(track);

  // Packages and the phone turn a few degrees towards the pointer and catch the light.
  function tilt(area, pick, strength) {
    let node = null;
    const rest = () => {
      if (node) ['--tilt-x','--tilt-y','--sheen'].forEach(name => node.style.removeProperty(name));
      node = null;
    };
    area.addEventListener('pointermove', e => {
      if (quiet || e.pointerType !== 'mouse' || pointer) { rest(); return; }
      const next = pick(e.target);
      if (next !== node) rest();
      node = next;
      if (!node) return;
      const r = node.getBoundingClientRect();
      const x = clamp((e.clientX - r.left)/r.width), y = clamp((e.clientY - r.top)/r.height);
      node.style.setProperty('--tilt-x', (.5 - y) * strength + 'deg');
      node.style.setProperty('--tilt-y', (x - .5) * strength + 'deg');
      node.style.setProperty('--sheen', x * 100 + '%');
    }, {passive:true});
    area.addEventListener('pointerleave', rest);
  }
  tilt(track, target => target.closest('.belt button'), 22);
  tilt($('.phone-group'), () => $('.phone'), 13);
  tilt(detail, target => target.closest('#box'), 26);
  document.addEventListener('visibilitychange', () => { previous = 0; runBelt(); });

  // Relative sensitivity. Based on Andrea Volpato's spektrafilm 800T profile,
  // https://github.com/andreavolpato/spektrafilm (CC BY-SA 4.0).
  // 100 * 10^(log_sensitivity - channel maximum), rounded to 0.01%.
  // These transformed series remain CC BY-SA 4.0 https://creativecommons.org/licenses/by-sa/4.0/
  const curves = [
    [0.11,0.11,0.12,0.13,0.14,0.15,0.16,0.17,0.18,0.2,0.21,0.23,0.25,0.27,0.3,0.33,0.37,0.41,0.46,0.52,0.58,0.67,0.76,0.88,1.02,1.2,1.41,1.62,1.8,1.94,1.98,1.84,1.66,1.49,1.49,1.93,2.85,3.71,4.79,7.19,11.59,20.11,32.43,41.76,48.87,56.79,65.64,79.18,91.08,90.35,85.64,82.79,83.58,91.11,99.59,100,90.85,64.21,42.35,27.16,17.71,11.84,8.1,5.66,4.03,2.93,2.16,1.61,1.23,0.94,0.73,0.58,0.46,0.37,0.3,0.25,0.2,0.17,0.14,0.12,0.1],
    [0.19,0.21,0.24,0.27,0.3,0.35,0.4,0.46,0.54,0.64,0.76,0.92,1.11,1.37,1.68,2,2.24,2.45,2.79,3.92,6.1,9.97,15.48,21.93,27.82,32.64,36.6,41.17,46.18,52.39,59.86,70.01,81.61,92.96,100,93.48,83.08,74.21,64.97,55.94,42.12,22.5,9.11,3.11,1.11,0.43,0.17,0.07,0.03,0.02,0.01,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0],
    [42.86,57.45,71.29,85.68,96.95,100,98.66,96.74,94.43,93.5,91.84,87.6,82.76,78.39,75.14,73.66,72.98,73.24,70.46,59.54,47.04,36.16,26.17,18.51,12.95,8.1,4.96,2.97,1.6,0.73,0.3,0.13,0.06,0.03,0.01,0.01,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0]
  ];
  const trace = $('#trace'), wave = $('#wave'), readings = all('.spectrum-stats span');
  const colors = ['#ff967d','#a8d792','#92bcff'];
  const plotX = i => 8 + i*4.8;
  const plotY = v => 112 - v;
  trace.innerHTML = '<path d="M8 12H392M8 62H392M8 112H392" stroke="#ffffff20" stroke-dasharray="2 4"/>' +
    curves.map((curve,k) => '<path class="response" stroke="' + colors[k] + '" d="M' +
      curve.map((y,i) => plotX(i) + ' ' + plotY(y)).join(' L') + '"/>').join('') +
    '<line y1="0" y2="120" stroke="#fff9ec99"/>' +
    colors.map(color => '<circle r="4" fill="' + color + '" stroke="#141511" stroke-width="1.6"/>').join('');
  const dots = all('circle',trace);
  const emulsion = $('.develop figure');
  // Approximate display colour of one wavelength. Decorative: it only tints the illustration.
  function beam(nm) {
    const ramp = (a,b) => clamp((nm - a)/(b - a));
    const red = nm < 440 ? .55 * (1 - ramp(380,440)) : ramp(505,585);
    const green = nm < 505 ? ramp(440,495) : 1 - ramp(580,650);
    const blue = 1 - ramp(488,512);
    const ends = .35 + .65 * Math.min(ramp(375,425), 1 - ramp(690,790));
    return 'rgb(' + [red,green,blue].map(v => Math.round(255 * v * ends)).join(' ') + ')';
  }
  function sample() {
    const index = (Number(wave.value) - 380)/5;
    const x = plotX(index);
    $('#wave-out').textContent = wave.value + ' nm';
    emulsion.style.setProperty('--beam', beam(Number(wave.value)));
    ['x1','x2'].forEach(attr => $('line',trace).setAttribute(attr,x));
    curves.forEach((curve, i) => {
      dots[i].setAttribute('cx',x);
      dots[i].setAttribute('cy',plotY(curve[index]));
      readings[i].textContent = 'RGB'[i] + ' ' + curve[index].toFixed(1) + '%';
    });
    wave.setAttribute('aria-valuetext', wave.value + ' 纳米，' + readings.map(item => item.textContent).join('，'));
  }
  wave.oninput = sample;
  sample();
  const glow = $('#glow'), density = $('#density');
  function fader(input, value) {
    input.style.setProperty('--fill', input.value/input.max*100 + '%');
    input.previousElementSibling.querySelector('output').textContent = value;
  }
  glow.oninput = () => {
    fader(glow, glow.value + '%');
    $('.signal').style.setProperty('--flare', glow.value/100);
    $('.signal').style.setProperty('--radius', .44 + glow.value * .011);
  };
  density.oninput = () => {
    fader(density, Number(density.value).toFixed(2));
    const transmittance = 10 ** -Number(density.value);
    $('#through').textContent = (transmittance * 100).toFixed(2) + '%';
    $('.transmit').style.setProperty('--pass',transmittance);
    density.setAttribute('aria-valuetext', '密度 ' + density.value + '，透光率 ' + $('#through').textContent);
  };
  glow.oninput();
  density.oninput();

  const steps = all('.steps button'), screens = all('.phone img');
  let step = 0;
  const folding = new WeakMap();
  // Height is animated from where the pane is now, so a quick second tap reverses it cleanly.
  function fold(pane, open) {
    const height = pane.hidden ? 0 : pane.offsetHeight;
    folding.get(pane)?.cancel();
    folding.delete(pane);
    pane.hidden = !open;
    if (quiet || !pane.animate || (open ? height === pane.scrollHeight : !height)) return;
    pane.hidden = false;
    pane.style.overflow = 'clip';
    const move = pane.animate([
      {height:height + 'px', opacity:height ? 1 : 0},
      {height:(open ? pane.scrollHeight : 0) + 'px', opacity:open ? 1 : 0}
    ], {duration:440, easing:curve});
    folding.set(pane, move);
    move.onfinish = move.oncancel = () => {
      if (folding.has(pane) && folding.get(pane) !== move) return;
      if (folding.get(pane) === move) pane.hidden = !open;
      folding.delete(pane);
      pane.style.overflow = '';
    };
  }
  function showStep(index) {
    const direction = index < step ? -1 : 1, next = wrap(index,steps.length), changed = next !== step;
    step = next;
    frame(screens,step);
    if (changed) animate(screens[step], [{transform:'translateX(' + direction*100 + '%)'},{transform:'none'}], 620);
    steps.forEach((button,i) => {
      button.setAttribute('aria-expanded',i === step);
      fold(document.getElementById(button.getAttribute('aria-controls')), i === step);
      screens[i].setAttribute('aria-hidden',i !== step);
    });
  }
  steps.forEach((button, i) => button.onclick = () => {
    if (step === i) {
      const pane = document.getElementById(button.getAttribute('aria-controls'));
      const open = button.getAttribute('aria-expanded') !== 'true';
      button.setAttribute('aria-expanded',open);
      fold(pane,open);
      return;
    }
    showStep(i);
    if (phone.matches && $('.phone').getBoundingClientRect().bottom < innerHeight * .4) {
      $('.phone').scrollIntoView({block:'start'});
    }
  });
  swipe($('.phone'), dir => showStep(step + dir));
  showStep(0);

  // The Latest release page is the valid fallback during publication or API rate limits.
  // Follow only the repository's stable release and exact release asset naming scheme.
  const apk = $('#apk');
  async function updateDownload() {
    const repo = 'zy839971925-zyy/Argentroom';
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 5500);
    try {
      const response = await fetch('https://api.github.com/repos/' + repo + '/releases/latest', {
        signal:controller.signal, credentials:'omit', referrerPolicy:'no-referrer', redirect:'error'
      });
      if (!response.ok) return;
      const release = await response.json();
      const tag = release.tag_name;
      if (release.draft || release.prerelease || !/^v\d{1,4}\.\d{1,4}\.\d{1,4}$/.test(tag)) return;
      const rank = v => v.slice(1).split('.').reduce((total,n) => total * 10000 + Number(n),0);
      const current = $('span',apk).textContent.trim();
      if (/^v\d{1,4}\.\d{1,4}\.\d{1,4}$/.test(current) && rank(tag) <= rank(current)) return;
      const filename = 'Argentroom-' + tag + '.apk';
      const url = 'https://github.com/' + repo + '/releases/download/' + tag + '/' + filename;
      if (!release.assets.some(a => a.name === filename && a.browser_download_url === url && a.state === 'uploaded')) return;
      apk.href = url;
      $('span',apk).textContent = tag;
    } catch { /* Keep the link to the official Latest release page. */ }
    finally { clearTimeout(timeout); }
  }
  if (location.protocol === 'https:' && location.hostname === 'zy839971925-zyy.github.io') {
    const releaseWatcher = new IntersectionObserver(([entry]) => {
      if (entry.isIntersecting) { releaseWatcher.disconnect(); updateDownload(); }
    }, {rootMargin:'900px 0px'});
    releaseWatcher.observe(apk);
  }

  // One scroll read per frame. Geometry is remeasured only if the layout changes.
  const links = all('#bar nav a[href^="#"]');
  const chapters = [...links.map(link => $(link.hash)), $('#download')];
  const experiments = all('.experiment'), projections = all('.develop figure');
  const stageLinks = all('.stage-links a');
  const bar = $('#bar'), projector = $('.projector'), finish = $('.finish'), device = $('.phone');
  const table = $('.light-table');
  let sizes = {}, scheduled = false, active = -1, projection = -1;
  const getTop = el => el.getBoundingClientRect().top + scrollY;
  function measure() {
    sizes = {
      start:chapters.map(getTop), steps:experiments.map(getTop),
      pinned:projector.offsetHeight, table:getTop(table), tableH:table.offsetHeight, hero:hero.offsetHeight,
      height:html.scrollHeight, finish:getTop(finish), finalHeight:finish.offsetHeight,
      device:getTop($('#editor')) + $('#editor').offsetHeight / 2
    };
    measureBelt();
    glideTabs();
    schedule();
  }
  function selectProjection(i) {
    if (i === projection) return;
    projection = i;
    projections.forEach((f,k) => {
      f.classList.toggle('lit',i === k);
      f.setAttribute('aria-hidden',i !== k);
      if (i === k) stageLinks[k].setAttribute('aria-current','step');
      else stageLinks[k].removeAttribute('aria-current');
    });
  }
  function sync() {
    scheduled = false;
    const y = Math.max(0,scrollY), vh = innerHeight;
    const section = sizes.start.reduce((v,t,i) => y + vh * .32 >= t ? i : v,0);
    const focus = phone.matches || vh <= 520 ? y + 68 + sizes.pinned + (vh - sizes.pinned - 68) * .36 : y + vh * .49;
    const phase = focus < sizes.steps[1] ? 0 : focus < sizes.steps[2] ? 1 : 2;
    if (section !== active) {
      active = section;
      links.forEach((link,i) => {
        if (i === active) link.setAttribute('aria-current','location');
        else link.removeAttribute('aria-current');
      });
    }
    selectProjection(phase);
    bar.classList.toggle('solid',y > Math.min(100, sizes.hero*.12));
    bar.style.setProperty('--progress',clamp(y / Math.max(1,sizes.height-vh)));
    if (y <= sizes.hero + 24 || quiet) {
      const delta = quiet ? 0 : y;
      hero.style.setProperty('--drift',delta * .27 + 'px');
      hero.style.setProperty('--lift',delta * -.095 + 'px');
      hero.style.setProperty('--fade',clamp(1 - delta/sizes.hero * 1.62));
    }
    if (quiet || (y + vh > sizes.table - 20 && y < sizes.table + sizes.tableH + 20)) {
      const d = clamp((y + vh - sizes.table)/(vh+sizes.tableH));
      table.style.setProperty('--scroll',quiet ? '0px' : (d-.5)*.28*sizes.tableH + 'px');
      table.style.setProperty('--scale',quiet ? '1' : 1.14-d*.14);
      table.style.setProperty('--advance',quiet ? '0px' : (d*-420).toFixed(1) + 'px');
    }
    if (quiet || (y + vh > sizes.finish - 40 && y < sizes.finish + sizes.finalHeight)) {
      const d = (y + vh/2 - sizes.finish - sizes.finalHeight/2) / (vh/2 + sizes.finalHeight/2);
      finish.style.setProperty('--fall',quiet ? '0px' : clamp(d,-1,1) * sizes.finalHeight * .115 + 'px');
    }
    if (quiet || Math.abs(y+vh/2-sizes.device)<vh*1.6) {
      const d = (y+vh/2-sizes.device)/vh;
      device.style.setProperty('--float',quiet || phone.matches ? '0px' : clamp(d,-1,1) * -27 + 'px');
    }
  }
  function schedule() {
    if (!scheduled) { scheduled = true; requestAnimationFrame(sync); }
  }
  function setMotion() {
    quiet = optedOut || reduce.matches;
    html.classList.toggle('reduced',quiet);
    motion.setAttribute('aria-pressed',quiet);
    motion.textContent = reduce.matches ? '已跟随系统减少动效' : quiet ? '恢复动效' : '减少动效';
    motion.disabled = reduce.matches;
    if (quiet) {
      // Settle only our active first-view values; touched sliders have
      // already transferred ownership and are never written again.
      [...demos.keys()].forEach(input => stopDemo(input,true));
      [...liveTweens].forEach(stop => stop(true));
      stopCarry(true);
      document.getAnimations().forEach(anim => anim.cancel());
      cancelAnimationFrame(pendingPan);pan(0,0);
      velocity = 0; destination = null;
    }
    pauseBelt(quiet);
    schedule();
  }
  motion.onclick = () => {
    optedOut = !optedOut;
    try { localStorage.setItem('ar-motion',optedOut ? 'off':'on'); } catch {}
    setMotion();
  };
  reduce.addEventListener('change',setMotion);
  window.addEventListener('storage', e => {if(e.key==='ar-motion'){optedOut=e.newValue==='off';setMotion();}});
  window.addEventListener('pagehide', () => {
    [...demos.keys()].forEach(input=>stopDemo(input,false));
    [...liveTweens].forEach(stop=>stop(false));
    stopCarry(false);
  });
  window.addEventListener('scroll',schedule,{passive:true});
  window.addEventListener('resize',measure,{passive:true});
  window.addEventListener('pageshow',measure);
  const geometry = new ResizeObserver(measure);
  [document.body, ...chapters, projector].forEach(node => geometry.observe(node));
  setMotion();
  measure();

  // Loops run only while their own picture is on screen.
  const awake = new IntersectionObserver(entries => entries.forEach(entry =>
    entry.target.classList.toggle('awake', entry.isIntersecting)));
  [hero, $('.develop'), $('.transmit')].forEach(el => awake.observe(el));

  // A still tile of noise, moved in steps like the grain of consecutive frames.
  (() => {
    const tile = document.createElement('canvas'), side = tile.width = tile.height = 144;
    const context = tile.getContext('2d');
    if (!context) return;
    const pixels = context.createImageData(side, side);
    for (let i = 0; i < pixels.data.length; i += 4) {
      pixels.data[i] = pixels.data[i+1] = pixels.data[i+2] = Math.random() < .5 ? 0 : 255;
      pixels.data[i+3] = Math.random() * 46;
    }
    context.putImageData(pixels, 0, 0);
    const grain = document.createElement('i');
    grain.className = 'grain';
    grain.style.backgroundImage = 'url(' + tile.toDataURL() + ')';
    cinema.append(grain);
  })();

  // The two catalogue figures count up once with the opening titles.
  if (!quiet) all('.tally').forEach(el => {
    const total = Number(el.textContent);
    tween(0, total, 1100, value => { el.textContent = Math.round(quiet ? total : value); }, 260);
  });

  // A lamp passes over each heading, then the rest of the block follows it in.
  const exposing = {maskImage:'linear-gradient(100deg,#000 42%,#0000 58%)', maskSize:'260% 100%', maskRepeat:'no-repeat'};
  function stage(block) {
    const parts = all('.eyebrow,h2,h3:not(.roman),.section-head>p,.finish p,.tabs,.text-link,.actions>*,.steps>div', block)
      .filter((el,i,list) => !list.some(other => other !== el && other.contains(el)));
    if (!parts.length || block.matches('.proof-grid,.phone-group')) {
      const turn = block.matches('.phone-group') ? 'perspective(1200px) rotateX(9deg) translateY(70px) scale(.94)' : 'translateY(34px)';
      const interactive=!!block.querySelector('button,a,input,select,[tabindex]');
      animate(block,[{opacity:interactive ? .94 : 0,transform:interactive?'translateY(6px)':turn},{opacity:1,transform:'none'}],interactive?320:950);
      return;
    }
    parts.forEach((el,i) => {
      const delay = i*75;
      if (el.matches('h2')) animate(el,[{...exposing,maskPosition:'100% 0'},{...exposing,maskPosition:'0 0'}],1250,{delay,easing:'cubic-bezier(.4,.1,.2,1)'});
      else {
        const interactive=el.matches('button,a,input,select,[tabindex]')||!!el.querySelector('button,a,input,select,[tabindex]');
        animate(el,[{opacity:interactive ? .94 : 0,transform:interactive?'translateY(5px)':'translateY(26px)'},{opacity:1,transform:'none'}],interactive?300:760,{delay:interactive?Math.min(delay,96):delay});
      }
      const rule = el.matches('.eyebrow') && $('i',el);
      if (rule) animate(rule,[{transform:'scaleX(0)',transformOrigin:'left'},{transform:'none',transformOrigin:'left'}],800,{delay:delay + 120});
    });
  }
  const entrances = new IntersectionObserver(entries => entries.forEach(entry => {
    if (!entry.isIntersecting) return;
    entrances.unobserve(entry.target);
    if (entry.target === glow) demonstrate(glow, 0, 1500, 250);
    else if (entry.target === density) demonstrate(density, 1.6, 1500, 250);
    else if (entry.target === trace) {
      demonstrate(wave, 400, 1700, 700);
      if (!quiet) all('.response',trace).forEach((path,i) => {
        const n = path.getTotalLength();
        path.animate([{strokeDasharray:n,strokeDashoffset:n},{strokeDasharray:n,strokeDashoffset:0}],
          {duration:1000,delay:70*i,fill:'backwards',easing:'cubic-bezier(.2,.7,.2,1)'});
      });
    } else stage(entry.target);
  }), {rootMargin:'0px 0px -4%'});
  [...all('.appear'), trace, glow, density].forEach(el => entrances.observe(el));

  // Moving between this page and the guide cross-fades. Honour the switch in the footer too.
  ['pageswap','pagereveal'].forEach(type => window.addEventListener(type, e => {
    if (quiet) e.viewTransition?.skipTransition();
  }));
})();
