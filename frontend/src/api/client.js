import axios from 'axios'
import { auth } from '../firebase.js'

export const api = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080/api',
})

api.interceptors.request.use(async (config) => {
  const currentUser = auth.currentUser
  if (currentUser) {
    config.headers.Authorization = `Bearer ${await currentUser.getIdToken()}`
  }
  return config
})

export function apiErrorMessage(error) {
  return error?.response?.data?.error || error?.message || 'Something went wrong. Please try again.'
}
