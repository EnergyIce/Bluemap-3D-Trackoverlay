// Drives the test map from server.py in headless Chromium: hover, click to follow, chase camera, looking
// around, flat view, panning, double click, Esc. Prints the camera state after each step, writes screenshots here.
const {chromium} = require('playwright');
(async () => {
  const browser = await chromium.launch({args: ['--use-gl=swiftshader', '--enable-unsafe-swiftshader']});
  const page = await browser.newPage({viewport: {width: 1000, height: 700}});
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  page.on('console', m => { if (m.type() === 'error' && !/404|Failed to load/.test(m.text())) errors.push(m.text()); });
  await page.goto('http://127.0.0.1:8765/#world:0:64:0:150:0:0:0:0:perspective');
  await page.waitForFunction(() => window.distantTrains && window.distantTrains.state.size > 0, null, {timeout: 30000});
  await page.waitForTimeout(1500);
  const S = () => page.evaluate(() => {
    const t = window.distantTrains, cm = t.viewer.controlsManager, f = t.follow;
    const tr = t.state.get('t1'), a = t.anchorsAt(tr, performance.now());
    const head = a[0], mid = a[1];
    const yaw = Math.atan2(head[0]-head[3], -(head[2]-head[5]));
    return {follow: f ? {chase: f.chase, blend: +f.blend.toFixed(2), yawOff: +f.yawOffset.toFixed(3)} : null,
      pos: [cm.position.x, cm.position.y, cm.position.z].map(v => +v.toFixed(1)), dist: +cm.distance.toFixed(1),
      rot: +cm.rotation.toFixed(3), angle: +cm.angle.toFixed(3), headYaw: +yaw.toFixed(3),
      mid: [(mid[0]+mid[3])/2, (mid[2]+mid[5])/2].map(v => +v.toFixed(1)),
      headMid: [(head[0]+head[3])/2, (head[2]+head[5])/2].map(v => +v.toFixed(1)),
      chip: t.chip.style.display, chipText: t.chip.textContent};
  });
  // Screen position of the middle carriage
  const screen = await page.evaluate(() => {
    const t = window.distantTrains, a = t.anchorsAt(t.state.get('t1'), performance.now())[1];
    const rect = t.viewer.rootElement.getBoundingClientRect();
    const v = new t.THREE.Vector3((a[0]+a[3])/2, (a[1]+a[4])/2 + 2, (a[2]+a[5])/2).project(t.viewer.camera);
    return [rect.left + (v.x+1)/2*rect.width, rect.top + (1-v.y)/2*rect.height];
  });
  await page.evaluate(() => { window.interactions = 0; window.bluemap.events.addEventListener('bluemapMapInteraction', () => window.interactions++); });
  await page.mouse.move(screen[0], screen[1]);
  await page.waitForTimeout(100);
  console.log('tooltip:', await page.evaluate(() => window.distantTrains.tooltip.textContent));
  await page.mouse.click(screen[0], screen[1]);
  await page.waitForTimeout(1000);
  console.log('after click', JSON.stringify(await S()));
  await page.mouse.click(100, 600); await page.waitForTimeout(300);
  console.log('interactions (want 1: only the empty-map click)', await page.evaluate(() => window.interactions), 'still following', !!(await page.evaluate(() => window.distantTrains.follow)));
  console.log('popup shown?', await page.evaluate(() => !!document.querySelector('.bm-marker-popup') && getComputedStyle(document.querySelector('#bm-marker-bm-popup-marker, .bm-marker-popup')).display));
  await page.waitForTimeout(1000);
  console.log('1s later', JSON.stringify(await S()));
  await page.screenshot({path: __dirname + '/follow-3d.png'});
  // zoom in with the wheel to enter chase
  await page.mouse.move(500, 350);
  for (let i = 0; i < 12; i++) { await page.mouse.wheel(0, -300); await page.waitForTimeout(80); }
  await page.waitForTimeout(3000);
  console.log('zoomed', JSON.stringify(await S()));
  await page.screenshot({path: __dirname + '/chase.png'});
  // look sideways: right-drag
  await page.mouse.move(500, 350); await page.mouse.down({button: 'right'});
  for (let i = 1; i <= 10; i++) { await page.mouse.move(500 + i * 30, 350); await page.waitForTimeout(30); }
  await page.mouse.up({button: 'right'});
  await page.waitForTimeout(800);
  console.log('looked', JSON.stringify(await S()));
  await page.screenshot({path: __dirname + '/chase-look.png'});
  await page.waitForTimeout(1200);
  console.log('still looking', JSON.stringify(await S()));
  await page.waitForTimeout(3500);
  console.log('recentred', JSON.stringify(await S()));
  // zoom out: leaves chase
  for (let i = 0; i < 12; i++) { await page.mouse.wheel(0, 300); await page.waitForTimeout(80); }
  await page.waitForTimeout(2000);
  console.log('zoomed out', JSON.stringify(await S()));
  // flat view
  await page.evaluate(() => window.bluemap.setFlatView(500));
  await page.waitForTimeout(2000);
  console.log('flat', JSON.stringify(await S()));
  await page.screenshot({path: __dirname + '/follow-flat.png'});
  // pan: stops following
  await page.mouse.move(500, 350); await page.mouse.down();
  for (let i = 1; i <= 5; i++) { await page.mouse.move(500 + i * 20, 350); await page.waitForTimeout(30); }
  await page.mouse.up();
  await page.waitForTimeout(500);
  console.log('panned', JSON.stringify(await S()));
  // double click on train in perspective: follow + chase
  await page.evaluate(() => window.bluemap.setPerspectiveView(300));
  await page.waitForTimeout(1500);
  const s2 = await page.evaluate(() => {
    const t = window.distantTrains, a = t.anchorsAt(t.state.get('t1'), performance.now())[0];
    const rect = t.viewer.rootElement.getBoundingClientRect();
    const v = new t.THREE.Vector3((a[0]+a[3])/2, (a[1]+a[4])/2 + 2, (a[2]+a[5])/2).project(t.viewer.camera);
    return [rect.left + (v.x+1)/2*rect.width, rect.top + (1-v.y)/2*rect.height];
  });
  await page.mouse.dblclick(s2[0], s2[1]);
  await page.waitForTimeout(2500);
  console.log('dblclick', JSON.stringify(await S()));
  await page.mouse.move(900, 100);
  await page.screenshot({path: __dirname + '/chase-22.png'});
  console.log('tooltip over sky:', await page.evaluate(() => window.distantTrains.tooltip.style.display));
  await page.keyboard.press('Escape');
  await page.waitForTimeout(200);
  console.log('esc', JSON.stringify(await S()));
  console.log('errors', errors);
  await browser.close();
})();
