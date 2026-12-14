import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';

export interface Game {
  appid: number;
  name: string;
  minutes: number;
  /** Última partida en segundos desde 1970; 0 si nunca o Steam no lo sabe. Falta en cachés antiguas. */
  lastPlayed?: number;
}

/** Duración estimada: mediana de quienes lo han pasado ("pasados") o aproximación con quienes lo han jugado. */
export interface Duration {
  hours: number;
  samples: number;
  source: 'pasados' | 'jugadores';
}

/** Quién ha iniciado sesión con Steam (null si nadie). */
export interface Me {
  steamid: string | null;
  name: string | null;
}

export interface Stats {
  totals: { games: number; played: number; hours: number };
  history: { date: string; counts: Record<string, number>; hours: number }[];
  hoursByTag: { tag: string; hours: number; games: number }[];
  lastPlayedByYear: { year: number; games: number }[];
  /** Las etiquetas que más pesan en tu perfil de gustos; `weight` de 0 a 1, relativo a la primera. */
  taste: { tag: string; weight: number }[];
}

/** Un reto del mes con lo conseguido hasta hoy según las fotos diarias. */
export interface Challenge {
  month: string;
  kind: 'pasar' | 'horas' | 'reducir';
  label: string;
  target: number;
  progress: number;
  done: boolean;
}

export interface StoreInfo {
  known: boolean;
  endless?: boolean;
  reason?: string;
}

/** Lo que el servidor sabe de la tienda de un juego de tu biblioteca. */
export interface Known {
  tags: string[];
  store?: StoreInfo;
}

/**
 * Juegos de tu biblioteca pendientes de datos de la tienda, ya completados y fallidos, y cuántos esperan a que se
 * consulten tus logros (falta en servidores antiguos).
 */
export interface Enrichment {
  pending: number;
  done: number;
  failed: number;
  achievements?: number;
}

/**
 * Lo que el servidor deduce de un juego por horas y logros, sin contar el estado elegido a mano. `unlocked` y `total`
 * faltan si aún no se han consultado los logros.
 */
export interface GameState {
  status: string;
  unlocked?: number;
  total?: number;
}

/** Estado deducido de cada juego de una biblioteca y cuántos logros quedan por consultar. */
export interface LibraryStatus {
  games: Record<number, GameState>;
  pending: number;
}

/** Juego del backlog puntuado por el servidor; `reasons` son las etiquetas que más pesan a su favor. */
export interface Scored {
  appid: number;
  score: number;
  affinity: number;
  reasons: string[];
  duration: number | null;
}

/**
 * De dónde sale una recomendación: lo juegan perfiles parecidos al tuyo, o sus etiquetas encajan con lo que juegas.
 */
export type SuggestionSource = 'vecinos' | 'contenido';

/** Juego que no tienes: lo juegan perfiles parecidos al tuyo o encaja con lo que juegas. */
export interface Suggestion {
  appid: number;
  name: string;
  score: number;
  source: SuggestionSource;
  /** Perfiles parecidos que lo han jugado (0 si ninguno) y su media de horas. */
  players: number;
  hours: number;
  /** Hasta 2 juegos tuyos a los que se parece (vacío si no se conocen sus etiquetas). */
  because: string[];
  /** Si sale por contenido: las etiquetas tuyas que más encajan con él. */
  tags: string[];
}

export interface SimilarResult {
  neighbors: number;
  /** Cuánto ha pesado lo que juegan los perfiles parecidos (0 a 1); el resto, el contenido. */
  weight: number;
  games: Suggestion[];
}

export class ApiError extends Error {
  constructor(
    message: string,
    readonly status: number,
    readonly retryAfter?: number,
  ) {
    super(message);
  }
}

type Params = Record<string, string | number>;

/**
 * Peticiones al backend. Devuelve promesas, que se leen mejor con async/await en los componentes. Los errores ya
 * llegan como ApiError desde apiErrorInterceptor; el catch es por si alguien usa Api sin él (algunos tests).
 */
@Injectable({ providedIn: 'root' })
export class Api {
  private readonly http = inject(HttpClient);

  async get<T>(url: string, params: Params = {}): Promise<T> {
    try {
      return await firstValueFrom(this.http.get<T>(url, { params }));
    } catch (e) {
      throw toApiError(e);
    }
  }

  async post<T>(url: string, body: unknown, params: Params = {}): Promise<T> {
    try {
      return await firstValueFrom(this.http.post<T>(url, body, { params }));
    } catch (e) {
      throw toApiError(e);
    }
  }

  async put<T>(url: string, body: unknown, params: Params = {}): Promise<T> {
    try {
      return await firstValueFrom(this.http.put<T>(url, body, { params }));
    } catch (e) {
      throw toApiError(e);
    }
  }

  async delete<T>(url: string, params: Params = {}): Promise<T> {
    try {
      return await firstValueFrom(this.http.delete<T>(url, { params }));
    } catch (e) {
      throw toApiError(e);
    }
  }
}

/** Convierte cualquier error de HttpClient en un ApiError con un mensaje en español que se pueda enseñar tal cual. */
export function toApiError(e: unknown): ApiError {
  if (e instanceof ApiError) return e; // ya convertido por el interceptor
  if (!(e instanceof HttpErrorResponse)) return new ApiError(String(e), 0);
  if (e.status === 0) return new ApiError('No puedo conectar con el servidor. ¿Está en marcha?', 0);
  const body = e.error;
  const wait = retryAfter(e);
  if (typeof body?.error === 'string') return new ApiError(body.error, e.status, wait);
  // un 429 de algo que haya delante (un proxy) sin nuestro JSON: el mismo mensaje que daría el servidor
  if (e.status === 429)
    return new ApiError(
      `Vas muy rápido: espera ${wait ? wait + ' s' : 'un poco'} y vuelve a intentarlo.`,
      429,
      wait,
    );
  return new ApiError(`El servidor respondió ${e.status} de forma inesperada`, e.status, wait);
}

/**
 * Segundos que hay que esperar tras un 429. El servidor los manda en el JSON y en la cabecera Retry-After; la
 * cabecera sirve también si el 429 no viene del servidor sino de algo que haya delante (un proxy) sin nuestro JSON.
 */
function retryAfter(e: HttpErrorResponse): number | undefined {
  if (typeof e.error?.retryAfter === 'number') return e.error.retryAfter;
  const header = Number(e.headers?.get('Retry-After'));
  return header > 0 ? header : undefined;
}
