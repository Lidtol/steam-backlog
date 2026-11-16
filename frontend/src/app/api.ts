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
}

export interface StoreInfo {
  known: boolean;
  endless?: boolean;
  reason?: string;
}

/** Juego del backlog puntuado por el servidor; `reasons` son las etiquetas que más pesan a su favor. */
export interface Scored {
  appid: number;
  score: number;
  affinity: number;
  reasons: string[];
  duration: number | null;
}

/** Juego que no tienes y que juegan perfiles parecidos al tuyo. */
export interface Suggestion {
  appid: number;
  name: string;
  score: number;
  players: number;
  hours: number;
}

export interface SimilarResult {
  neighbors: number;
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

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

/** Peticiones al backend, con mensajes entendibles si está caído o no responde con JSON. */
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

  // <storeapi>
  // Pide a la tienda a través del servidor. Si Steam limita (429), espera lo que indique el servidor y reintenta.
  async store<T>(url: string, params: Params, setMsg: (msg: string) => void): Promise<T> {
    for (;;) {
      try {
        return await this.get<T>(url, params);
      } catch (e) {
        if (!(e instanceof ApiError) || e.status !== 429) throw e;
        for (let s = e.retryAfter || 300; s > 0; s--) {
          setMsg(
            `Steam ha limitado las peticiones. Reanudo en ${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`,
          );
          await sleep(1000);
        }
      }
    }
  }
  // </storeapi>
}

function toApiError(e: unknown): ApiError {
  if (!(e instanceof HttpErrorResponse)) return new ApiError(String(e), 0);
  if (e.status === 0) return new ApiError('No puedo conectar con el servidor. ¿Está en marcha?', 0);
  const body = e.error;
  if (typeof body?.error === 'string') return new ApiError(body.error, e.status, body.retryAfter);
  return new ApiError(`El servidor respondió ${e.status} de forma inesperada`, e.status);
}
