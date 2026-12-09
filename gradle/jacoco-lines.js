// Adds a column with the percentage of covered lines next to "Lines" in every table of the JaCoCo HTML report.
(function () {
  var t = document.getElementById('coveragetable');
  if (!t) return;
  var num = function (s) { return parseInt((s || '').replace(/[^\d]/g, ''), 10) || 0; };
  var head = t.tHead.rows[0];
  var li = -1;
  for (var i = 0; i < head.cells.length; i++) {
    if (head.cells[i].textContent.trim() === 'Lines') { li = i; break; }
  }
  if (li < 0) return;

  var th = document.createElement('td');
  th.className = 'ctr2';
  th.textContent = 'Line cov.';
  head.insertBefore(th, head.cells[li + 1]);

  var rows = [].slice.call(t.tBodies[0].rows);
  if (t.tFoot) rows = rows.concat([].slice.call(t.tFoot.rows));
  rows.forEach(function (r) {
    var missed = num(r.cells[li - 1].textContent);
    var total = num(r.cells[li].textContent);
    var td = document.createElement('td');
    td.className = 'ctr2';
    td.textContent = total ? (100 * (total - missed) / total).toFixed(1) + '%' : 'n/a';
    r.insertBefore(td, r.cells[li + 1]);
  });
})();
