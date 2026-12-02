import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { useAuth } from '../context/AuthContext.jsx'
import { useToast } from '../context/ToastContext.jsx'
import Badge from '../components/Badge.jsx'
import { TextField } from '../components/Fields.jsx'
import { fullName } from '../data/remoteStore.js'

const ROLE_LABEL = {
  STUDENT: 'Student / Organization Representative',
  FACULTY: 'Faculty / Staff',
  ADMIN: 'Room Administrator',
}

export default function Profile() {
  const { user, logout, updateProfile } = useAuth()
  const navigate = useNavigate()
  const toast = useToast()
  const [editing, setEditing] = useState(false)
  const [phoneNumber, setPhoneNumber] = useState(user.phoneNumber || '')
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  function signOut() {
    logout()
    navigate('/login', { replace: true })
  }

  function cancelEdit() {
    setPhoneNumber(user.phoneNumber || '')
    setError('')
    setEditing(false)
  }

  async function saveProfile(e) {
    e.preventDefault()
    const value = phoneNumber.trim()
    const digitCount = value.replace(/\D/g, '').length
    if (value && (!/^\+?[0-9](?:[0-9\s().-]*[0-9])?$/.test(value) || digitCount < 7 || digitCount > 15)) {
      setError('Enter a phone number with 7 to 15 digits. You may use +, spaces, parentheses, or hyphens.')
      return
    }

    setSaving(true)
    setError('')
    const result = await updateProfile(value)
    setSaving(false)
    if (result.error) {
      setError(result.error)
      return
    }
    setEditing(false)
    toast('Contact number updated.')
  }

  return (
    <div className="page-narrow">
      <h1>Profile</h1>
      <div className="card" style={{ marginTop: 14 }}>
        <div className="card-title" style={{ fontSize: 18 }}>{fullName(user)}</div>
        <div style={{ marginTop: 6 }}><Badge tone="blue">{ROLE_LABEL[user.role]}</Badge></div>
        <dl className="detail-grid">
          <dt>Email</dt><dd>{user.email}</dd>
          <dt>ID number</dt><dd>{user.idNumber}</dd>
          <dt>Organization</dt><dd>{user.organization}</dd>
          <dt>Contact number</dt><dd>{user.phoneNumber || 'Not provided'}</dd>
        </dl>
        {!editing ? (
          <button type="button" className="btn btn-outline btn-block" style={{ marginTop: 16 }}
            onClick={() => setEditing(true)}>
            Edit contact number
          </button>
        ) : (
          <form onSubmit={saveProfile} noValidate>
            <TextField
              label="Contact number (optional)" type="tel" autoComplete="tel" value={phoneNumber}
              onChange={(e) => { setPhoneNumber(e.target.value); setError('') }}
              error={error} hint="Use 7 to 15 digits; you can include a country code."
            />
            <div className="form-row" style={{ marginTop: 12 }}>
              <button type="button" className="btn btn-outline" onClick={cancelEdit} disabled={saving}>Cancel</button>
              <button type="submit" className="btn btn-primary" disabled={saving}>
                {saving ? 'Saving...' : 'Save contact number'}
              </button>
            </div>
          </form>
        )}
      </div>
      <button type="button" className="btn btn-outline btn-block" style={{ marginTop: 16 }} onClick={signOut}>
        Log out
      </button>
    </div>
  )
}
