// ── Gastos fijos: renta, luz, internet... lo que se paga cada mes, por sucursal y de la empresa ──
// El estado de resultados resta de la utilidad la parte que le toca al periodo que se consulta.

async function pantallaGastosFijos() {
  const s = Sesion.obtener();
  if (!Sesion.tiene('REPORTES_GERENCIA')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para ver los gastos fijos.</div>'; return; }
  const admin = SUPERIOR.includes(s.rol);
  root.innerHTML = `
    ${cabeceraPantalla(ic('receipt') + ' Gastos fijos', 'Lo que se paga cada mes: renta, luz, internet...', '<button class="btn btn-gris btn-chico" id="gf-volver">Volver a reportes</button>')}
    <div id="gf-form"></div>
    <div id="gf-lista"><div class="vacio">Cargando...</div></div>
    <div class="ayuda">Cada mes cuenta completo; si en Reportes consultas una parte del mes, se toma la parte proporcional a sus días. Para que un gasto deje de
      contarse desde cierta fecha, ponle «Hasta»; si lo quitas, desaparece también de los meses pasados. Si un gasto ya lo pagas con efectivo de caja, no lo captures
      aquí: se contaría dos veces.</div>`;
  document.getElementById('gf-volver').onclick = () => navegar('#/reportes');

  const falla = (err) => err.network ? 'Sin conexión con el servidor.' : err.message;
  let sucursales = [], gastos = [], editando = null, abierto = false;
  try {
    sucursales = (await api('GET', '/api/tiendas')).filter(t => !t.esAlmacen && t.activo !== false && (admin || t.codti === s.codti));
  } catch (err) {
    document.getElementById('gf-lista').innerHTML = `<div class="mensaje error">${escapar(falla(err))}</div>`;
    return;
  }

  async function cargar() {
    try { gastos = await api('GET', '/api/gastos-fijos'); }
    catch (err) { document.getElementById('gf-lista').innerHTML = `<div class="mensaje error">${escapar(falla(err))}</div>`; return; }
    pintarLista();
  }

  function pintarForm() {
    const cont = document.getElementById('gf-form');
    if (!abierto) {
      cont.innerHTML = '<button class="btn btn-verde" id="gf-nuevo" style="margin-bottom:12px;">' + ic('plus') + ' Agregar un gasto fijo</button>';
      document.getElementById('gf-nuevo').onclick = () => { editando = null; abierto = true; pintarForm(); };
      return;
    }
    const g = editando;
    const hoy = new Date();
    const primero = fechaISOCorta(new Date(hoy.getFullYear(), hoy.getMonth(), 1));
    const opciones = (admin ? [`<option value="">Empresa (general)</option>`] : [])
      .concat(sucursales.map(t => `<option value="${t.codti}" ${g && g.codti === t.codti ? 'selected' : ''}>${escapar(t.nombre)}</option>`)).join('');
    cont.innerHTML = `
      <div class="tarjeta">
        <h2 style="margin-top:0;">${g ? 'Editar gasto fijo' : 'Nuevo gasto fijo'}</h2>
        <label class="obligatorio">Pertenece a</label>
        <select id="gf-ambito">${opciones}</select>
        <label class="obligatorio">Concepto</label>
        <input id="gf-concepto" maxlength="100" placeholder="Ej. Renta del local" value="${g ? escapar(g.concepto) : ''}">
        <label class="obligatorio">Monto de cada mes</label>
        <input id="gf-monto" type="number" inputmode="decimal" step="0.01" min="0" value="${g ? g.montoMensual : ''}">
        <label class="obligatorio">Se cuenta desde</label>
        <input id="gf-desde" type="date" value="${g ? g.desde : primero}">
        <label class="casilla"><input type="checkbox" id="gf-vigente" ${!g || !g.hasta ? 'checked' : ''}> Sigue vigente (sin fecha final)</label>
        <div id="gf-hasta-cont" class="${!g || !g.hasta ? 'oculto' : ''}"><label>Hasta</label><input id="gf-hasta" type="date" value="${g && g.hasta ? g.hasta : ''}"></div>
        <label>Notas (opcional)</label>
        <input id="gf-notas" maxlength="255" value="${g && g.notas ? escapar(g.notas) : ''}">
        <div class="grupo-botones" style="margin-top:10px;">
          <button class="btn btn-verde" id="gf-guardar">Guardar</button>
          <button class="btn btn-gris" id="gf-cancelar">Cancelar</button>
        </div>
      </div>`;
    document.getElementById('gf-vigente').onchange = (e) => document.getElementById('gf-hasta-cont').classList.toggle('oculto', e.target.checked);
    document.getElementById('gf-cancelar').onclick = () => { abierto = false; editando = null; pintarForm(); };
    document.getElementById('gf-guardar').onclick = async (e) => {
      const concepto = document.getElementById('gf-concepto').value.trim();
      const monto = Number(document.getElementById('gf-monto').value);
      const desde = document.getElementById('gf-desde').value;
      const vigente = document.getElementById('gf-vigente').checked;
      const hasta = document.getElementById('gf-hasta').value;
      const ambito = document.getElementById('gf-ambito').value;
      const error = !concepto ? 'Escribe el concepto del gasto (por ejemplo «Renta»).'
        : !(monto > 0) ? 'El monto de cada mes debe ser mayor a $0.'
        : !desde ? 'Indica desde cuándo se cuenta.'
        : !vigente && !hasta ? 'Indica hasta cuándo se cuenta, o marca que sigue vigente.'
        : !vigente && hasta < desde ? '«Hasta» no puede ser antes de «desde».'
        : !admin && ambito === '' ? 'Elige tu sucursal.' : null;
      if (error) { mostrarMensaje(root, error, 'error'); return; }
      const cuerpo = { codti: ambito === '' ? null : Number(ambito), concepto, montoMensual: monto, desde, hasta: vigente ? null : hasta,
        notas: document.getElementById('gf-notas').value.trim() || null };
      e.target.disabled = true;
      try {
        await api(g ? 'PUT' : 'POST', g ? `/api/gastos-fijos/${g.idgasto}` : '/api/gastos-fijos', cuerpo);
        abierto = false; editando = null; pintarForm();
        mostrarMensaje(root, 'Guardado.', 'ok');
        cargar();
      } catch (err) {
        mostrarMensaje(root, falla(err), 'error');
        e.target.disabled = false;
      }
    };
  }

  function pintarLista() {
    const cont = document.getElementById('gf-lista');
    if (gastos.length === 0) { cont.innerHTML = '<div class="vacio">Todavía no hay gastos fijos. Agrega la renta, la luz, el internet...</div>'; return; }
    const ambitos = [...new Set(gastos.map(g => g.ambito))].sort((a, b) => a === 'Empresa' ? -1 : b === 'Empresa' ? 1 : a.localeCompare(b));
    cont.innerHTML = ambitos.map(a => {
      const items = gastos.filter(g => g.ambito === a);
      const mensual = items.filter(g => g.vigente).reduce((t, g) => t + Number(g.montoMensual), 0);
      return `
        <div class="tarjeta">
          <h2 style="margin-top:0;">${escapar(a)} <small style="font-weight:400;color:#64748b;">· ${formatoDinero(mensual)} al mes</small></h2>
          ${items.map(g => `
            <div class="orden-item">
              <div class="orden-cab"><span class="orden-folio">${escapar(g.concepto)}</span><strong>${formatoDinero(g.montoMensual)}</strong></div>
              <div class="orden-equipo">${g.vigente ? '<span class="pastilla lista">Vigente</span>' : '<span class="pastilla pendiente">No vigente</span>'}
                Desde ${fechaCortaMX(g.desde)}${g.hasta ? ' hasta ' + fechaCortaMX(g.hasta) : ' · sin fecha final'}${g.notas ? ' · ' + escapar(g.notas) : ''}</div>
              <div class="grupo-botones" style="margin-top:6px;">
                <button class="btn btn-gris btn-chico gf-editar" data-id="${g.idgasto}">${ic('pencil')} Editar</button>
                <button class="btn btn-gris btn-chico gf-quitar" data-id="${g.idgasto}">${ic('trash-2')} Quitar</button>
              </div>
            </div>`).join('')}
        </div>`;
    }).join('');
    const de = (b) => gastos.find(g => String(g.idgasto) === b.dataset.id);
    cont.querySelectorAll('.gf-editar').forEach(b => b.onclick = () => { editando = de(b); abierto = true; pintarForm(); window.scrollTo({ top: 0, behavior: 'smooth' }); });
    cont.querySelectorAll('.gf-quitar').forEach(b => b.onclick = async () => {
      const g = de(b);
      if (!confirm(`¿Quitar «${g.concepto}» (${g.ambito})?\n\nDesaparece también de los meses pasados del estado de resultados. Si solo quieres que deje de contarse desde una fecha, edítalo y ponle «Hasta».`)) return;
      b.disabled = true;
      try { await api('DELETE', `/api/gastos-fijos/${g.idgasto}`); cargar(); }
      catch (err) { mostrarMensaje(root, falla(err), 'error'); b.disabled = false; }
    });
  }

  pintarForm();
  cargar();
}
