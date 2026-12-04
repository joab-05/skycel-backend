/* Precios: todos los artículos con su precio actual y un solo lugar para cambiar el de varios a la vez (en todas las sucursales
   y la bodega) o para ponerles un descuento de liquidación. Es la misma pantalla de JSystem (usa /api/precios y /api/descuentos).
   Usa las funciones comunes de app.js. */

const PRECIOS_TIPOS = [['', 'Todos los artículos'], ['EQUIPO', 'Equipos'], ['ACCESORIO', 'Accesorios'], ['REFACCION', 'Refacciones'], ['SERVICIO', 'Servicios']];

const preciosPlano = (t) => String(t || '').normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase().trim();
const preciosEsEquipo = (t) => t === 'CELULAR' || t === 'TABLET';
const preciosTipo = (t) => preciosEsEquipo(t) ? 'Equipo' : t === 'SERVICIO' ? 'Servicio' : t === 'REFACCION' ? 'Refacción' : 'Accesorio';
/** Los artículos que cambian al tocar un renglón (varios si es un modelo con sus colores). */
const preciosPartes = (r) => r.partes || [r];
const preciosColores = (r) => {
  const c = [...new Set(preciosPartes(r).map(a => a.color).filter(x => x && x.trim()))].sort((a, b) => a.localeCompare(b, 'es'));
  return c.length > 1 ? `${c.length} colores: ${c.join(', ')}` : (c[0] || '');
};
const preciosTexto = (r) => r.precioMinimo == null ? '—'
  : r.precioMinimo === r.precioMaximo ? formatoDinero(r.precioMinimo) : `${formatoDinero(r.precioMinimo)} – ${formatoDinero(r.precioMaximo)}`;
/** Un número escrito a mano («$1,200», «-15 %»), o null si no lo es. */
const preciosNumero = (texto) => {
  const t = String(texto || '').replace(/[$,%\s]/g, '');
  return t !== '' && Number.isFinite(Number(t)) ? Number(t) : null;
};

/** Un renglón por modelo (mismo tipo, categoría y nombre sin color), ordenados por nombre. */
function preciosPorModelo(lista) {
  const grupos = new Map();
  for (const a of lista) {
    const modelo = a.modelo && a.modelo.trim() ? a.modelo : a.nombre;
    const clave = a.tipo + '|' + preciosPlano(a.categoria) + '|' + preciosPlano(modelo);
    if (!grupos.has(clave)) grupos.set(clave, []);
    grupos.get(clave).push(a);
  }
  const renglones = [...grupos.values()].map(g => {
    if (g.length === 1) return g[0];
    const uno = g[0];
    const de = (campo) => g.map(a => a[campo]).filter(v => v != null);
    const min = de('precioMinimo'), max = de('precioMaximo'), costo = de('costoMaximo');
    return {
      idprodmaster: uno.idprodmaster, nombre: uno.modelo && uno.modelo.trim() ? uno.modelo : uno.nombre, tipo: uno.tipo, categoria: uno.categoria,
      partes: g,
      precioMinimo: min.length ? Math.min(...min) : null, precioMaximo: max.length ? Math.max(...max) : null,
      costoMaximo: costo.length ? Math.max(...costo) : null, unidades: g.reduce((n, a) => n + (a.unidades || 0), 0),
      descuento: [...new Set(g.map(a => a.descuento).filter(Boolean))].join(' · '),
    };
  });
  return renglones.sort((a, b) => (a.nombre || '').localeCompare(b.nombre || '', 'es', { sensitivity: 'base' }));
}

async function pantallaPrecios() {
  if (!Sesion.tiene('INVENTARIO_EDITAR')) { root.innerHTML = '<div class="tarjeta">No tienes permiso para cambiar precios.</div>'; return; }
  const conDescuentos = Sesion.tiene('DESCUENTOS');
  const verCostos = Sesion.tiene('COSTOS_VER');
  root.innerHTML = `
    ${cabeceraPantalla(ic('badge-dollar-sign') + ' Precios', 'Cambia el precio de varios artículos a la vez, o pon una liquidación')}
    <div class="ayuda">Marca uno o varios renglones y usa los botones de abajo. El precio nuevo llega a todas las sucursales y a la bodega. Con «Juntar colores», cada renglón es un modelo y el cambio llega a todos sus colores.</div>
    <div class="tarjeta iv-filtros">
      <div class="pr-filtros">
        <input id="pr-buscar" type="search" placeholder="Buscar por nombre, categoría o color..." autocomplete="off">
        <select id="pr-tipo">${PRECIOS_TIPOS.map(([v, t]) => `<option value="${v}">${t}</option>`).join('')}</select>
        <label class="casilla-chica"><input type="checkbox" id="pr-juntar" checked> Juntar colores</label>
        <button type="button" id="pr-actualizar" class="btn btn-gris btn-chico">${ic('refresh-cw')} Actualizar</button>
      </div>
    </div>
    <div id="pr-lista"><div class="vacio">Cargando artículos...</div></div>
    <div class="barra-acciones">
      <span id="pr-cuantos" class="ba-texto"></span>
      <div class="ba-botones">
        <button type="button" id="pr-precio" class="btn btn-azul btn-chico" disabled>${ic('badge-dollar-sign')} Cambiar precio</button>
        ${conDescuentos ? `<button type="button" id="pr-descuento" class="btn btn-gris btn-chico" disabled>${ic('percent')} Descuento<span class="ba-largo"> o liquidación</span></button>
        <button type="button" id="pr-quitar" class="btn btn-gris btn-chico" disabled>${ic('x')} Quitar<span class="ba-largo"> descuento</span></button>` : ''}
      </div>
    </div>`;

  const $ = (id) => document.getElementById(id);
  const cont = $('pr-lista');
  const sigueAqui = () => document.getElementById('pr-lista') === cont;
  const errorDe = (err) => err.network ? 'Sin conexión con el servidor.' : err.message;
  const avisar = (texto, tipo) => { mostrarMensaje(root, texto, tipo); window.scrollTo(0, 0); };
  const ancha = window.matchMedia('(min-width: 900px)');

  let sueltos = [], visibles = [], ultimo = null;
  const elegidos = new Set();                 // idprodmaster de los renglones marcados
  let reglas = new Map();                     // idprodmaster → reglas de descuento activas

  const resumenDescuento = (de) => (de || []).map(r => {
    const valor = r.descuentoPorcentaje != null ? `${Number(r.descuentoPorcentaje)} %` : formatoDinero(r.descuentoFijo);
    const hasta = r.aplicacion === 'RANGO_FECHA' && r.fechaFin ? ' hasta ' + r.fechaFin.slice(0, 10).split('-').reverse().join('/') : '';
    return '−' + valor + hasta;
  }).join(' · ');

  const renglonesElegidos = () => visibles.filter(r => elegidos.has(r.idprodmaster));
  const reglasDe = (renglones) => renglones.flatMap(preciosPartes).flatMap(a => reglas.get(a.idprodmaster) || []);

  const actualizarBarra = () => {
    const n = elegidos.size;
    $('pr-cuantos').textContent = `${visibles.length} ${$('pr-juntar').checked ? 'modelos' : 'artículos'}` +
      (n ? ` · ${n} seleccionado${n === 1 ? '' : 's'}` : ' · marca uno o varios');
    $('pr-precio').disabled = !n;
    if (conDescuentos) {
      $('pr-descuento').disabled = !n;
      $('pr-quitar').disabled = !reglasDe(renglonesElegidos()).length;
    }
    const todos = $('pr-todos');
    if (todos) {
      todos.checked = !!visibles.length && n === visibles.length;
      todos.indeterminate = n > 0 && n < visibles.length;
    }
  };

  const pintar = () => {
    if (!visibles.length) { cont.innerHTML = '<div class="vacio">Ningún artículo coincide.</div>'; actualizarBarra(); return; }
    const marca = (r) => `<input type="checkbox" data-id="${r.idprodmaster}" ${elegidos.has(r.idprodmaster) ? 'checked' : ''}>`;
    const existencia = (r) => r.unidades ? r.unidades : '—';
    if (ancha.matches) {
      cont.innerHTML = `<div class="tarjeta iv-filtros"><div class="tabla-cont" style="display:block;"><table class="tabla pr-tabla">
        <thead><tr><th><input type="checkbox" id="pr-todos" title="Marcar todos los que se ven"></th><th>Artículo</th><th>Color</th><th>Tipo</th><th>Categoría</th>
          <th class="num">Precio de venta</th>${verCostos ? '<th class="num">Costo</th>' : ''}<th class="num">En existencia</th><th>Descuento vigente</th></tr></thead>
        <tbody>${visibles.map(r => `<tr data-id="${r.idprodmaster}" class="${elegidos.has(r.idprodmaster) ? 'marcado' : ''}">
          <td>${marca(r)}</td><td class="tabla-nombre">${escapar(r.nombre)}</td><td class="pr-color">${escapar(preciosColores(r))}</td>
          <td>${preciosTipo(r.tipo)}</td><td>${escapar(r.categoria || '')}</td><td class="num tabla-precio">${preciosTexto(r)}</td>
          ${verCostos ? `<td class="num">${r.costoMaximo == null ? '—' : formatoDinero(r.costoMaximo)}</td>` : ''}
          <td class="num">${existencia(r)}</td><td class="pr-desc">${escapar(r.descuento || '')}</td></tr>`).join('')}</tbody></table></div></div>`;
    } else {
      cont.innerHTML = `<label class="casilla-chica pr-todos-movil"><input type="checkbox" id="pr-todos"> Marcar todos los que se ven</label>` +
        visibles.map(r => {
          const colores = preciosColores(r);
          return `<label class="pr-ficha ${elegidos.has(r.idprodmaster) ? 'marcado' : ''}" data-id="${r.idprodmaster}">${marca(r)}
            <span class="pr-datos"><strong>${escapar(r.nombre)}</strong>
              <small>${preciosTipo(r.tipo)}${r.categoria ? ' · ' + escapar(r.categoria) : ''}${colores ? ' · ' + escapar(colores) : ''}</small>
              <small>En existencia: ${existencia(r)}${verCostos && r.costoMaximo != null ? ' · Costo ' + formatoDinero(r.costoMaximo) : ''}</small>
              ${r.descuento ? `<small class="pr-desc">${escapar(r.descuento)}</small>` : ''}</span>
            <span class="pr-monto">${preciosTexto(r)}</span></label>`;
        }).join('');
    }
    actualizarBarra();
  };

  const filtrar = () => {
    const palabras = preciosPlano($('pr-buscar').value).split(/\s+/).filter(Boolean);
    const tipo = $('pr-tipo').value;
    const todos = $('pr-juntar').checked ? preciosPorModelo(sueltos) : sueltos;
    visibles = todos.filter(r => {
      if (tipo === 'EQUIPO' ? !preciosEsEquipo(r.tipo) : tipo && r.tipo !== tipo) return false;
      const donde = preciosPlano(r.nombre) + ' ' + preciosPlano(r.categoria) + ' ' + preciosPlano(preciosColores(r));
      return palabras.every(p => donde.includes(p));
    });
    // lo que deja de verse se desmarca: así nunca cambia el precio de algo que no está a la vista
    const aLaVista = new Set(visibles.map(r => r.idprodmaster));
    [...elegidos].forEach(id => { if (!aLaVista.has(id)) elegidos.delete(id); });
    ultimo = null;
    pintar();
  };

  const cargar = async () => {
    let lista, activas = [];
    try { lista = await api('GET', '/api/precios', undefined, 30000); }
    catch (err) { if (sigueAqui()) cont.innerHTML = `<div class="mensaje error">${escapar(errorDe(err))}</div>`; return; }
    try { activas = await api('GET', '/api/descuentos'); } catch { /* sin permiso o sin respuesta: la columna queda vacía */ }
    if (!sigueAqui()) return;
    reglas = new Map();
    for (const r of activas) {
      if (r.idProductoMaster == null || r.activo === false) continue;
      if (!reglas.has(r.idProductoMaster)) reglas.set(r.idProductoMaster, []);
      reglas.get(r.idProductoMaster).push(r);
    }
    lista.forEach(a => { a.descuento = resumenDescuento(reglas.get(a.idprodmaster)); });
    sueltos = lista;
    filtrar();
  };

  // ── Marcar ──
  const marcar = (id, si) => {
    if (si) elegidos.add(id); else elegidos.delete(id);
    const fila = cont.querySelector(`[data-id="${id}"]:not(input)`);
    if (!fila) return;
    fila.classList.toggle('marcado', si);
    fila.querySelector('input[type=checkbox]').checked = si;
  };
  cont.addEventListener('click', (e) => {
    if (e.target.id === 'pr-todos') {
      const si = e.target.checked;
      visibles.forEach(r => marcar(r.idprodmaster, si));
      actualizarBarra();
      return;
    }
    const fila = e.target.closest('[data-id]');
    if (!fila || fila.id === 'pr-todos') return;
    if (e.target.closest('label.pr-ficha') && e.target.tagName !== 'INPUT') return;   // la etiqueta ya marca su casilla
    const id = Number(fila.dataset.id);
    const si = e.target.tagName === 'INPUT' ? e.target.checked : !elegidos.has(id);
    const indice = visibles.findIndex(r => r.idprodmaster === id);
    if (e.shiftKey && ultimo !== null) {     // con Shift: todo lo que hay entre el anterior y este
      const [a, b] = [ultimo, indice].sort((x, y) => x - y);
      for (let i = a; i <= b; i++) marcar(visibles[i].idprodmaster, si);
    } else {
      marcar(id, si);
    }
    ultimo = indice;
    actualizarBarra();
  });

  let espera = null;
  $('pr-buscar').addEventListener('input', () => { clearTimeout(espera); espera = setTimeout(() => { if (sigueAqui()) filtrar(); }, 150); });
  $('pr-tipo').onchange = filtrar;
  $('pr-juntar').onchange = () => { elegidos.clear(); filtrar(); };
  $('pr-actualizar').onclick = cargar;
  const alCambiarAncho = () => { if (!sigueAqui()) ancha.removeEventListener('change', alCambiarAncho); else if (sueltos.length) pintar(); };
  ancha.addEventListener('change', alCambiarAncho);

  const tituloDe = (renglones) => renglones.length === 1 ? renglones[0].nombre : `${renglones.length} artículos seleccionados`;

  // ── Cambiar el precio ──
  $('pr-precio').onclick = () => {
    const renglones = renglonesElegidos();
    if (!renglones.length) return;
    const v = abrirVentana('Cambiar precio', `
      <strong>${escapar(tituloDe(renglones))}</strong>
      <label class="casilla"><input type="radio" name="pr-modo" value="0" checked> Un precio nuevo para todos</label>
      <input id="pr-fijo" type="number" min="0" step="0.01" inputmode="decimal" data-moneda placeholder="0.00">
      <label class="casilla"><input type="radio" name="pr-modo" value="1"> Subir o bajar un porcentaje</label>
      <input id="pr-pct" type="text" placeholder="Ej. 10 (sube 10 %) o -15 (baja 15 %)" disabled>
      <label class="casilla"><input type="radio" name="pr-modo" value="2"> Subir o bajar una cantidad en pesos</label>
      <input id="pr-monto" type="text" placeholder="Ej. 50 (sube $50) o -30 (baja $30)" disabled>
      <label>Redondeo del precio que queda</label>
      <select id="pr-redondeo"><option value="0">Sin redondear</option><option value="1">Al peso</option><option value="5">A múltiplos de $5</option><option value="10">A múltiplos de $10</option></select>
      <div class="ventana-tabla"><table class="tabla-simple"><thead><tr><th>Artículo</th><th class="num">Ahora</th><th class="num">Quedará</th></tr></thead><tbody id="pr-vista"></tbody></table></div>
      <div id="pr-aviso" class="aviso-ambar"></div>
      <div class="grupo-botones"><button type="button" class="btn btn-gris" id="pr-cancelar">Cancelar</button>
        <button type="button" class="btn btn-azul" id="pr-aplicar">${ic('circle-check')} Aplicar a todas las sucursales</button></div>`);
    const q = (sel) => v.cuerpo.querySelector(sel);
    const campos = [q('#pr-fijo'), q('#pr-pct'), q('#pr-monto')];
    const modoActual = () => Number(q('input[name=pr-modo]:checked').value);
    const nuevos = new Map();   // idprodmaster → precio que queda

    const redondear = (n) => {
      const a = Number(q('#pr-redondeo').value);
      return a ? Math.round(n / a) * a : Math.round(n * 100) / 100;
    };
    const precioNuevo = (articulo, modo) => {
      const escrito = preciosNumero(campos[modo].value);
      if (escrito == null) return null;
      const base = articulo.precioMaximo || 0;
      return redondear(modo === 0 ? escrito : modo === 1 ? base * (1 + escrito / 100) : base + escrito);
    };
    const recalcular = () => {
      const modo = modoActual();
      let bajoCosto = 0, invalidos = 0;
      nuevos.clear();
      const filas = renglones.map(r => {
        let min = null, max = null, mal = false, barato = false;
        for (const a of preciosPartes(r)) {
          // subir o bajar parte del precio de cada color; un color sin existencias no tiene de dónde partir
          if (modo !== 0 && r.partes && a.precioMaximo == null && r.precioMaximo != null) continue;
          const nuevo = precioNuevo(a, modo);
          if (nuevo == null || nuevo <= 0) { mal = true; continue; }
          nuevos.set(a.idprodmaster, nuevo);
          if (min == null || nuevo < min) min = nuevo;
          if (max == null || nuevo > max) max = nuevo;
          if (a.costoMaximo != null && nuevo < a.costoMaximo) barato = true;
        }
        if (mal || min == null) invalidos++;
        else if (barato) bajoCosto++;
        const quedara = mal || min == null ? '—' : min === max ? formatoDinero(min) : `${formatoDinero(min)} – ${formatoDinero(max)}`;
        return `<tr><td>${escapar(r.nombre)}</td><td class="num">${preciosTexto(r)}</td><td class="num"><strong>${quedara}</strong></td></tr>`;
      });
      q('#pr-vista').innerHTML = filas.join('');
      q('#pr-aplicar').disabled = invalidos > 0;
      q('#pr-aviso').textContent = invalidos > 0 ? (invalidos === renglones.length ? '' : 'Algún artículo quedaría en $0 o menos: revisa el cambio.')
        : bajoCosto > 0 ? `⚠ ${bajoCosto} artículo(s) quedarían por debajo de su costo.` : '';
    };
    v.cuerpo.querySelectorAll('input[name=pr-modo]').forEach(radio => {
      radio.onchange = () => {
        campos.forEach((c, i) => { c.disabled = i !== modoActual(); });
        campos[modoActual()].focus();
        recalcular();
      };
    });
    campos.forEach(c => c.addEventListener('input', recalcular));
    q('#pr-redondeo').onchange = recalcular;
    q('#pr-cancelar').onclick = v.cerrar;
    recalcular();
    campos[0].focus();

    q('#pr-aplicar').onclick = async () => {
      const cambios = [...nuevos].map(([idprodmaster, precio]) => ({ idprodmaster, precioVenta: Math.round(precio * 100) / 100 }));
      const distintos = renglones.filter(r => r.partes && r.precioMinimo != null && r.precioMinimo !== r.precioMaximo).length;
      const cuantos = cambios.length === renglones.length ? `${cambios.length} artículo(s)`
        : `${renglones.length} modelo(s), ${cambios.length} artículos contando cada color`;
      if (!confirm(`¿Aplicar el cambio?\n\nCambiará el precio de ${cuantos}, en TODAS las sucursales y en la bodega (las existencias y los equipos disponibles). Las ventas ya hechas no cambian.`
        + (modoActual() === 0 && distintos > 0 ? `\n\nOjo: ${distintos} modelo(s) tenían precios distintos entre colores o sucursales; quedarán todos con el mismo.` : ''))) return;
      q('#pr-aplicar').disabled = true;
      try {
        await api('PUT', '/api/precios', cambios, 90000);
        v.cerrar();
        if (!sigueAqui()) return;
        elegidos.clear();
        avisar(`Precios actualizados: ${cuantos} con su precio nuevo en todas las sucursales.`, 'ok');
        cargar();
      } catch (err) {
        if (!v.abierta()) return;
        q('#pr-aplicar').disabled = false;
        alert('No se pudo cambiar el precio: ' + errorDe(err) + (err.network ? '\n\nActualiza la lista para ver si alcanzó a cambiar.' : ''));
      }
    };
  };

  if (!conDescuentos) { cargar(); return; }

  // ── Descuento o liquidación ──
  $('pr-descuento').onclick = () => {
    const renglones = renglonesElegidos();
    if (!renglones.length) return;
    const hoy = new Date(), en15 = new Date(hoy.getFullYear(), hoy.getMonth(), hoy.getDate() + 15);
    const dia = (d) => fechaLocalISO(d).slice(0, 10);
    const v = abrirVentana('Descuento o liquidación', `
      <strong>${escapar(tituloDe(renglones))}</strong>
      <label>Nombre</label><input id="pr-d-nombre" value="Liquidación" maxlength="100">
      <label>Descuento</label>
      <div class="pr-opciones">
        <label class="casilla-chica"><input type="radio" name="pr-d-tipo" value="pct" checked> Porcentaje %</label>
        <label class="casilla-chica"><input type="radio" name="pr-d-tipo" value="fijo"> Monto fijo $</label>
      </div>
      <input id="pr-d-valor" type="text" inputmode="decimal" placeholder="Ej. 20">
      <label>Cuánto dura</label>
      <div class="pr-opciones">
        <label class="casilla-chica"><input type="radio" name="pr-d-vigencia" value="siempre"> Hasta que lo quite</label>
        <label class="casilla-chica"><input type="radio" name="pr-d-vigencia" value="hasta" checked> Hasta una fecha</label>
        <label class="casilla-chica"><input type="radio" name="pr-d-vigencia" value="rango"> Entre dos fechas</label>
      </div>
      <div class="fila" id="pr-d-fechas">
        <div><label>Del</label><input id="pr-d-desde" type="date" value="${dia(hoy)}"></div>
        <div><label>Al</label><input id="pr-d-hasta" type="date" value="${dia(en15)}"></div>
      </div>
      <div class="ventana-tabla"><table class="tabla-simple"><thead><tr><th>Artículo</th><th class="num">Precio</th><th class="num">Quedaría en</th></tr></thead><tbody id="pr-d-vista"></tbody></table></div>
      <div class="grupo-botones"><button type="button" class="btn btn-gris" id="pr-d-cancelar">Cancelar</button>
        <button type="button" class="btn btn-azul" id="pr-d-crear">${ic('circle-check')} Poner el descuento</button></div>`);
    const q = (sel) => v.cuerpo.querySelector(sel);
    const esPct = () => q('input[name=pr-d-tipo]:checked').value === 'pct';
    const vigencia = () => q('input[name=pr-d-vigencia]:checked').value;
    const pintarVista = () => {
      const valor = preciosNumero(q('#pr-d-valor').value);
      q('#pr-d-vista').innerHTML = renglones.map(r => {
        const precio = r.precioMaximo || 0;
        const queda = valor == null ? '—' : formatoDinero(Math.max(0, precio - (esPct() ? precio * valor / 100 : valor)));
        return `<tr><td>${escapar(r.nombre)}</td><td class="num">${formatoDinero(precio)}</td><td class="num"><strong>${queda}</strong></td></tr>`;
      }).join('');
    };
    const alternar = () => {
      q('#pr-d-fechas').classList.toggle('oculto', vigencia() === 'siempre');
      q('#pr-d-desde').disabled = vigencia() !== 'rango';
    };
    v.cuerpo.querySelectorAll('input[name=pr-d-tipo]').forEach(r => { r.onchange = pintarVista; });
    v.cuerpo.querySelectorAll('input[name=pr-d-vigencia]').forEach(r => { r.onchange = alternar; });
    q('#pr-d-valor').addEventListener('input', pintarVista);
    q('#pr-d-cancelar').onclick = v.cerrar;
    pintarVista();
    alternar();

    q('#pr-d-crear').onclick = async () => {
      const porPoner = renglones.flatMap(preciosPartes);
      const nombre = q('#pr-d-nombre').value.trim();
      const valor = preciosNumero(q('#pr-d-valor').value);
      const desde = q('#pr-d-desde').value, hasta = q('#pr-d-hasta').value;
      if (!nombre) { alert('Escribe cómo se llama (por ejemplo, «Liquidación de fundas»).'); return; }
      const prueba = valor == null ? null : esPct() ? (renglones[0].precioMaximo || 0) * valor / 100 : valor;
      if (prueba == null || prueba <= 0) { alert('Escribe un descuento mayor a 0.'); return; }
      if (esPct() && valor >= 100) { alert('Un porcentaje de 100 o más dejaría el artículo gratis.'); return; }
      if (vigencia() !== 'siempre' && (!hasta || (vigencia() === 'rango' && !desde))) { alert('Indica la fecha.'); return; }
      if (!confirm(`¿Poner el descuento?\n\nSe crea una regla de descuento por cada uno de los ${porPoner.length} artículo(s)${porPoner.length > renglones.length ? ' (cada color cuenta)' : ''}, válida en todas las sucursales. Se aplica sola al cobrar y la puedes quitar aquí mismo.`)) return;
      const boton = q('#pr-d-crear');
      boton.disabled = true;
      let hechos = 0, falla = null;
      for (const a of porPoner) {
        boton.textContent = `Poniendo ${hechos + 1} de ${porPoner.length}...`;
        const regla = { nombre: `${nombre} · ${a.nombre}`.slice(0, 100), idProductoMaster: a.idprodmaster, activo: true,
          aplicacion: vigencia() === 'siempre' ? 'SIEMPRE' : 'RANGO_FECHA' };
        regla[esPct() ? 'descuentoPorcentaje' : 'descuentoFijo'] = valor;
        if (vigencia() !== 'siempre') {
          regla.fechaInicio = vigencia() === 'rango' ? desde : dia(new Date());
          regla.fechaFin = hasta;
        }
        try { await api('POST', '/api/descuentos', regla); hechos++; }
        catch (err) { falla = errorDe(err); break; }
      }
      v.cerrar();
      if (!sigueAqui()) return;
      if (falla) avisar(`Se puso en ${hechos} de ${porPoner.length} artículos: ${falla}`, 'error');
      else avisar(`Descuento puesto en ${hechos} artículo(s). Se aplica solo al cobrar.`, 'ok');
      cargar();
    };
  };

  $('pr-quitar').onclick = async () => {
    const quitar = reglasDe(renglonesElegidos());
    if (!quitar.length) return;
    if (!confirm(`¿Quitar el descuento?\n\nSe desactivan ${quitar.length} regla(s) de descuento de los artículos elegidos. Siguen en Descuentos, por si quieres volver a activarlas.`)) return;
    $('pr-quitar').disabled = true;
    let falla = null;
    for (const r of quitar) {
      try { await api('PATCH', `/api/descuentos/${r.iddescuento}/activo?activo=false`); }
      catch (err) { falla = errorDe(err); break; }
    }
    if (!sigueAqui()) return;
    if (falla) avisar('No se pudo quitar: ' + falla, 'error');
    else avisar('Descuento quitado.', 'ok');
    cargar();
  };

  cargar();
}
