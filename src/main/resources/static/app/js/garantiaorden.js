'use strict';

// ── Garantía de una reparación ────────────────────────────────────────────
// Se pone desde la orden: cuánto dura y una nota opcional. Cuenta desde la entrega; el cliente la ve en su seguimiento.

// Los botones llegan hasta 1 mes; un plazo mayor solo se escribe a mano en «Otro»
const GARANTIA_PLAZOS = [[7, '7 días'], [15, '15 días'], [30, '1 mes']];
const GARANTIA_NOMBRES_PLAZO = { 1: '1 día', 30: '1 mes', 60: '2 meses', 90: '3 meses', 180: '6 meses', 365: '1 año' };
const GARANTIA_NOTAS = ['No cubre golpes ni humedad.', 'Solo cubre la pieza cambiada.', 'Presenta tu comprobante para hacerla válida.'];

/** «3 meses», «1 año», «45 días». */
function textoPlazo(dias) {
  return GARANTIA_NOMBRES_PLAZO[Number(dias)] || dias + ' días';
}

/** Una fecha «2027-01-03» sin que la zona horaria la recorra un día. */
function diaLocal(iso) { return new Date(String(iso).slice(0, 10) + 'T00:00:00'); }
function diaLargo(d) { return d.toLocaleDateString('es-MX', { day: 'numeric', month: 'long', year: 'numeric' }); }

/** Días que le quedan (0 = vence hoy; negativo = ya venció). */
function diasDeGarantiaRestantes(hasta) {
  const hoy = new Date();
  hoy.setHours(0, 0, 0, 0);
  return Math.round((diaLocal(hasta) - hoy) / 86400000);
}

function pastillaGarantiaOrden(o) {
  if (!o.fechaGarantiaHasta) return '';
  const quedan = diasDeGarantiaRestantes(o.fechaGarantiaHasta);
  if (quedan < 0) return `<span class="pastilla entregada">${ic('shield-check')} Garantía vencida</span>`;
  const texto = quedan === 0 ? 'Vence hoy' : `Quedan ${quedan} ${quedan === 1 ? 'día' : 'días'}`;
  return `<span class="pastilla ${quedan <= 7 ? 'reparacion' : 'lista'}">${ic('shield-check')} ${texto}</span>`;
}

/** Marca corta para los listados: solo mientras la garantía sigue vigente. */
function insigniaGarantia(o) {
  return o.estado === 4 && o.fechaGarantiaHasta && diasDeGarantiaRestantes(o.fechaGarantiaHasta) >= 0
    ? ` <span class="pastilla lista" title="En garantía hasta ${escapar(diaLargo(diaLocal(o.fechaGarantiaHasta)))}">${ic('shield-check')} Garantía</span>` : '';
}

function puedeDarGarantia(o) {
  const s = Sesion.obtener();
  if (o.estado === 5 || o.noQuedoMotivo || !Sesion.tiene('TALLER_TRABAJAR')) return false;
  if (SUPERIOR.includes(s.rol) || s.tecnicoEncargado) return true;
  // su técnico (el mostrador no); la que el cliente ya se llevó ya no la cambia él
  return s.rol === 'TECNICO' && o.idTecnico === s.idusuario && !(o.estado === 4 && o.fechaGarantiaHasta);
}

function tarjetaGarantiaOrden(o) {
  const puede = puedeDarGarantia(o);
  if (!o.diasGarantia && !puede) return '';
  const entregada = o.estado === 4;
  const resumen = o.diasGarantia
    ? `<div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap;"><strong style="font-size:20px;">${textoPlazo(o.diasGarantia)}</strong>${pastillaGarantiaOrden(o)}</div>
       <p class="ayuda">${o.fechaGarantiaHasta ? 'Vence el ' + diaLargo(diaLocal(o.fechaGarantiaHasta)) + '.' : 'Empieza a contar el día que se entregue el equipo.'}</p>
       ${o.garantiaNota ? `<p style="margin:6px 0;">${escapar(o.garantiaNota)}</p>` : ''}`
    : `<p class="ayuda">Sin garantía registrada.${entregada ? '' : ' No se pone sola: si debe llevarla, agrégala.'}</p>`;
  return `<div class="tarjeta" id="gr-tarjeta"${o.diasGarantia ? ' style="border-left:5px solid #15803d;"' : ''}>
    <h2>${ic('shield-check')} Garantía de la reparación</h2>
    ${resumen}
    <div class="grupo-botones" style="flex-wrap:wrap;">
      ${puede ? `<button type="button" id="gr-abrir" class="btn btn-azul">${ic(o.diasGarantia ? 'clipboard-pen' : 'plus')} ${o.diasGarantia ? 'Cambiar garantía' : 'Agregar garantía'}</button>` : ''}
      ${entregada && o.fechaGarantiaHasta ? `<button type="button" id="gr-imprimir" class="btn btn-gris">${ic('printer')} Imprimir garantía</button>` : ''}
      ${puede && o.diasGarantia ? `<button type="button" id="gr-quitar" class="btn btn-gris">${ic('x')} Quitar</button>` : ''}
    </div>
    ${puede ? `<div id="gr-form" class="oculto" style="margin-top:12px;">
      <label class="obligatorio">¿Cuánto tiempo de garantía?</label>
      <div class="chips" style="flex-wrap:wrap;overflow:visible;">
        ${GARANTIA_PLAZOS.map(([d, t]) => `<button type="button" class="chip gr-plazo" data-d="${d}">${t}</button>`).join('')}
        <button type="button" class="chip gr-plazo" data-d="otro">Otro</button>
      </div>
      <div id="gr-otro" class="oculto"><label>Días de garantía</label><input id="gr-dias" type="number" min="1" max="1095" step="1" inputmode="numeric" style="max-width:140px;"></div>
      <p id="gr-vence" class="ayuda" style="font-weight:700;"></p>
      <label>Nota para el cliente (opcional)</label>
      <textarea id="gr-nota" maxlength="200" placeholder="Qué cubre y qué no">${escapar(o.garantiaNota || '')}</textarea>
      <div class="chips" style="flex-wrap:wrap;overflow:visible;">${GARANTIA_NOTAS.map((n, i) => `<button type="button" class="chip gr-idea" data-i="${i}">+ ${escapar(n)}</button>`).join('')}</div>
      <div class="grupo-botones"><button type="button" id="gr-guardar" class="btn btn-verde">Guardar garantía</button><button type="button" id="gr-cancelar" class="btn btn-gris">Cancelar</button></div>
    </div>` : ''}
  </div>`;
}

/** Conecta los botones de la tarjeta; {@code recargar} vuelve a pintar la orden y {@code fallo} muestra el error. */
function montarGarantiaOrden(o, recargar, fallo) {
  const imprimir = document.getElementById('gr-imprimir');
  if (imprimir) imprimir.onclick = () => imprimirComprobanteOrden(o, true);
  const abrir = document.getElementById('gr-abrir');
  if (!abrir) return;
  const form = document.getElementById('gr-form');
  const otro = document.getElementById('gr-otro');
  const inputDias = document.getElementById('gr-dias');
  const nota = document.getElementById('gr-nota');
  let elegido = null;   // días, o 'otro'

  const diasElegidos = () => elegido === 'otro' ? Math.floor(Number(inputDias.value)) : Number(elegido);
  const pintar = () => {
    form.querySelectorAll('.gr-plazo').forEach(b => b.classList.toggle('activo', b.dataset.d === String(elegido)));
    otro.classList.toggle('oculto', elegido !== 'otro');
    const d = diasElegidos();
    const vence = document.getElementById('gr-vence');
    if (!(d >= 1 && d <= 1095)) { vence.textContent = ''; return; }
    const base = o.estado === 4 && o.fechaEntrega ? diaLocal(o.fechaEntrega) : new Date();
    base.setDate(base.getDate() + d);
    vence.textContent = (o.estado === 4 ? 'Vence el ' : 'Si se entrega hoy, vence el ') + diaLargo(base) + '.';
  };

  abrir.onclick = () => {
    form.classList.toggle('oculto');
    if (o.diasGarantia && elegido === null) {
      elegido = GARANTIA_PLAZOS.some(p => p[0] === o.diasGarantia) ? o.diasGarantia : 'otro';
      inputDias.value = o.diasGarantia;
      pintar();
    }
  };
  form.querySelectorAll('.gr-plazo').forEach(b => b.onclick = () => {
    elegido = b.dataset.d === 'otro' ? 'otro' : Number(b.dataset.d);
    pintar();
    if (elegido === 'otro') inputDias.focus();
  });
  inputDias.addEventListener('input', pintar);
  form.querySelectorAll('.gr-idea').forEach(b => b.onclick = () => {
    const idea = GARANTIA_NOTAS[Number(b.dataset.i)];
    const actual = nota.value.trim();
    if (!actual.includes(idea)) nota.value = (actual ? actual + ' ' : '') + idea;
    if (nota.value.length > 200) nota.value = actual;
  });
  document.getElementById('gr-cancelar').onclick = () => form.classList.add('oculto');

  const guardar = document.getElementById('gr-guardar');
  guardar.onclick = async () => {
    const dias = diasElegidos();
    if (!(dias >= 1 && dias <= 1095)) { fallo(new Error('Elige cuánto dura la garantía (de 1 a 1095 días).')); return; }
    guardar.disabled = true;
    try {
      await api('PUT', `/api/ordenes-servicio/${o.idorden}/garantia`, { dias, nota: nota.value.trim() || null });
      recargar();
    } catch (err) { guardar.disabled = false; fallo(err); }
  };
  const quitar = document.getElementById('gr-quitar');
  if (quitar) quitar.onclick = async () => {
    if (!confirm('¿Quitar la garantía de esta reparación?')) return;
    try { await api('DELETE', `/api/ordenes-servicio/${o.idorden}/garantia`); recargar(); } catch (err) { fallo(err); }
  };
}

/** Al recibir un equipo: ¿este cliente o este IMEI todavía tienen una reparación en garantía? */
async function avisarGarantiasVigentes(contenedor, telefono, imei) {
  if (!contenedor) return;
  const q = new URLSearchParams();
  if (telefono) q.set('telefono', telefono);
  if (imei) q.set('imei', imei);
  if (!q.toString()) { contenedor.innerHTML = ''; return; }
  try {
    const lista = await api('GET', '/api/ordenes-servicio/garantias-vigentes?' + q);
    contenedor.innerHTML = lista.map(g => `
      <div class="mensaje" style="display:block;background:#fef9c3;color:#713f12;border:1px solid #facc15;text-align:left;">
        ${ic('shield-check')} <strong>${g.mismoEquipo ? 'Este equipo está en garantía' : 'Este cliente tiene una reparación en garantía'}</strong><br>
        ${escapar(g.folio)} · ${escapar(g.equipo)} · ${escapar(g.sucursal)} · vence el ${diaLargo(diaLocal(g.garantiaHasta))}
        ${g.nota ? '<br>' + escapar(g.nota) : ''}
        <br><a href="#/orden/${g.idorden}" target="_blank" rel="noopener">Ver la orden</a>
      </div>`).join('');
  } catch (e) {
    contenedor.innerHTML = '';   // sin conexión o sin permiso: la recepción sigue igual
  }
}
